package btcrenaud.gui.editor.web

import btcrenaud.gui.demo.DemoPackInstaller
import btcrenaud.gui.demo.DemoPackNames
import btcrenaud.gui.demo.DemoPackResult
import btcrenaud.gui.demo.DemoPackRun
import btcrenaud.gui.demo.StagingLock
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import com.typewritermc.core.extension.annotations.TypewriterCommand
import com.typewritermc.engine.paper.command.dsl.CommandTree
import com.typewritermc.engine.paper.command.dsl.sender
import com.typewritermc.engine.paper.command.dsl.withPermission
import com.typewritermc.engine.paper.entry.StagingManager
import com.typewritermc.engine.paper.logger
import com.typewritermc.engine.paper.snippets.snippet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.koin.java.KoinJavaComponent

// Replies are snippets (rule 13): editable, translatable, English by default. Tags: <link>…</link> opens the link,
// <url> prints it, <seconds> is its lifetime.
private val linkMessage: String by snippet(
    "${EditorNames.SNIPPET_PREFIX}.link",
    "<gray>OmniGUI editor, single use, valid <seconds> s:</gray> <link><aqua><u>open the editor</u></aqua></link>",
)
private val offMessage: String by snippet(
    "${EditorNames.SNIPPET_PREFIX}.off",
    "<red>The OmniGUI editor is off: set editor.enabled to true in plugins/Typewriter/gui_editor.yml, then reload Typewriter.</red>",
)
private val failedMessage: String by snippet(
    "${EditorNames.SNIPPET_PREFIX}.failed",
    "<red>The OmniGUI editor is enabled but did not start: the server log says why (lines with [OmniGUI] or [GUI]). Fix the cause, then reload Typewriter.</red>",
)
private val playersOnlyMessage: String by snippet(
    "${EditorNames.SNIPPET_PREFIX}.players-only",
    "<red>Run this command in game: the link is personal, and the console output is written to the server log.</red>",
)

// Replies of `/tw omnigui demo`. Tags: <page>, <created>, <updated>, <unchanged>, <removed>, <entry> (the entry to trigger), <detail>.
private val demoDoneMessage: String by snippet(
    "${EditorNames.DEMO_SNIPPET_PREFIX}.done",
    "<green>OmniGUI demo written to the staging page <page>: <created> created, <updated> updated, <unchanged> unchanged, <removed> removed.</green> " +
        "<gray>Publish it (Typewriter panel or OmniGUI editor), then run /tw trigger <entry>.</gray>",
)
private val demoRefusedMessage: String by snippet(
    "${EditorNames.DEMO_SNIPPET_PREFIX}.refused",
    "<red>The OmniGUI demo was not fully written: <detail>. Fix this and run the command again.</red>",
)
// Tag: <skipped>, the entries left out as `id (type)`.
private val demoSkippedMessage: String by snippet(
    "${EditorNames.DEMO_SNIPPET_PREFIX}.skipped",
    "<yellow>Not written, no loaded extension declares their type: <skipped>. " +
        "The fact tier menu needs BasicExtension for its fact; its buttons and tiers do nothing without it.</yellow>",
)
private val demoBusyMessage: String by snippet(
    "${EditorNames.DEMO_SNIPPET_PREFIX}.busy",
    "<red>The staging is in use (an editor save or a publish): run the command again in a moment.</red>",
)

private fun CommandSender.sendDemoMessage(template: String, vararg tags: TagResolver) =
    sendMessage(MiniMessage.miniMessage().deserialize(template, *tags))

private fun CommandSender.reply(result: DemoPackResult) = when (result) {
    is DemoPackResult.Installed -> {
        if (result.skipped.isNotEmpty()) {
            sendDemoMessage(demoSkippedMessage, Placeholder.unparsed("skipped", result.skipped.joinToString(", ")))
        }
        replyDone(result)
    }
    is DemoPackResult.Refused ->
        if (result.reason == DemoPackResult.Reason.BUSY) sendDemoMessage(demoBusyMessage)
        else sendDemoMessage(demoRefusedMessage, Placeholder.unparsed("detail", result.detail))
}

private fun CommandSender.replyDone(result: DemoPackResult.Installed) = sendDemoMessage(
    demoDoneMessage,
    Placeholder.unparsed("page", DemoPackNames.PAGE_ID),
    Placeholder.unparsed("created", result.created.toString()),
    Placeholder.unparsed("updated", result.updated.toString()),
    Placeholder.unparsed("unchanged", result.unchanged.toString()),
    Placeholder.unparsed("removed", result.removed.toString()),
    Placeholder.unparsed("entry", DemoPackNames.INDEX_ENTRY),
)

/** The production wiring of the demo: the engine's staging, the staging lock shared with the editor, the theme textures of the pack folder. */
private fun productionDemoRun() = DemoPackRun(
    lock = StagingLock.shared,
    installer = DemoPackInstaller(staging = { KoinJavaComponent.get(StagingManager::class.java) }),
    ensureTextures = {
        val typewriter = checkNotNull(Bukkit.getPluginManager().getPlugin("Typewriter")) { "Typewriter is not loaded" }
        StandalonePackGenerator.ensureDefaultAssets(EditorApi.assetsDir(typewriter))
    },
    onTexturesFailed = { logger.warning("[OmniGUI] The theme textures could not be written (${it.javaClass.simpleName}): the next pack build writes them.") },
)

/**
 * `/tw omnigui editor`: sends the one-time editor link to the player who asked, and to nobody else.
 * `/tw omnigui demo`: writes the demo pages into the staging (idempotent), for whoever has the permission.
 */
@TypewriterCommand
internal fun CommandTree.omniGuiCommand() = literal(EditorNames.COMMAND) {
    literal(EditorNames.SUBCOMMAND_DEMO) {
        withPermission(EditorNames.PERMISSION_DEMO)
        executes {
            val requester = sender
            // Off the server threads: the pack folder is on disk, and the staging may be busy.
            CoroutineScope(Dispatchers.IO).launch { requester.reply(productionDemoRun().run()) }
        }
    }
    literal(EditorNames.SUBCOMMAND_EDITOR) {
        withPermission(EditorNames.PERMISSION_EDITOR)
        executes {
            val player = sender as? Player ?: run {
                sender.sendMessage(MiniMessage.miniMessage().deserialize(playersOnlyMessage))
                return@executes
            }
            val link = EditorHostService.issueLink(player.uniqueId) ?: run {
                val reason = if (EditorHostService.state == EditorHostService.State.DISABLED) offMessage else failedMessage
                player.sendMessage(MiniMessage.miniMessage().deserialize(reason))
                return@executes
            }
            player.sendMessage(
                MiniMessage.miniMessage().deserialize(
                    withReachableLink(linkMessage),
                    Placeholder.styling("link", ClickEvent.openUrl(link)),
                    Placeholder.unparsed("url", link),
                    Placeholder.unparsed("seconds", (EditorSessions.CODE_LIFETIME_MILLIS / 1000).toString()),
                ),
            )
        }
    }
}
