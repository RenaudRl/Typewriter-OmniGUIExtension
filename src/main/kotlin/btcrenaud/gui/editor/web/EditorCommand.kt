package btcrenaud.gui.editor.web

import com.typewritermc.core.extension.annotations.TypewriterCommand
import com.typewritermc.engine.paper.command.dsl.CommandTree
import com.typewritermc.engine.paper.command.dsl.sender
import com.typewritermc.engine.paper.command.dsl.withPermission
import com.typewritermc.engine.paper.snippets.snippet
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player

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
private val playersOnlyMessage: String by snippet(
    "${EditorNames.SNIPPET_PREFIX}.players-only",
    "<red>Run this command in game: the link is personal, and the console output is written to the server log.</red>",
)

/** `/tw omnigui editor`: sends the one-time editor link to the player who asked, and to nobody else. */
@TypewriterCommand
internal fun CommandTree.omniGuiCommand() = literal(EditorNames.COMMAND) {
    literal(EditorNames.SUBCOMMAND_EDITOR) {
        withPermission(EditorNames.PERMISSION_EDITOR)
        executes {
            val player = sender as? Player ?: run {
                sender.sendMessage(MiniMessage.miniMessage().deserialize(playersOnlyMessage))
                return@executes
            }
            val link = EditorHostService.issueLink(player.uniqueId) ?: run {
                player.sendMessage(MiniMessage.miniMessage().deserialize(offMessage))
                return@executes
            }
            player.sendMessage(
                MiniMessage.miniMessage().deserialize(
                    linkMessage,
                    Placeholder.styling("link", ClickEvent.openUrl(link)),
                    Placeholder.unparsed("url", link),
                    Placeholder.unparsed("seconds", (EditorSessions.CODE_LIFETIME_MILLIS / 1000).toString()),
                ),
            )
        }
    }
}
