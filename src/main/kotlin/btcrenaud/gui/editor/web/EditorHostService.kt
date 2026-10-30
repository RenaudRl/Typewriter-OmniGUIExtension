package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.pack.carrier.GlyphLoadEvents
import btcrenaud.gui.editor.pack.carrier.ItemsAdderCarrier
import btcrenaud.gui.resourcepack.reader.ItemsAdderPackReader
import btcrenaud.gui.resourcepack.reader.PackPlugin
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.bukkit.Bukkit
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.logging.Level

/**
 * [template] as the operator wrote it, with the clickable address added when it holds neither `<link>` nor `<url>`: an
 * edited snippet may restyle or translate the link message, never leave the player without the link. Kept out of
 * `EditorCommand.kt`, whose snippets need the engine to load.
 */
internal fun withReachableLink(template: String): String =
    if ("<link" in template || "<url>" in template) template else "$template <link><url></link>"

/**
 * Owns the running [EditorHost] across the extension's life: started by the initializer when `editor.enabled`,
 * stopped by its `shutdown()` (reload) AND by the disabling of the Typewriter plugin itself.
 *
 * Why both: at a full server stop Typewriter calls the extensions' `shutdown()` only at the end of its own
 * `onDisable`, after a series of engine shutdowns, and on the bench no shutdown line of ours ever appeared. The
 * `PluginDisableEvent` of Typewriter is fired by the server for the plugin whatever happens inside it, so the port
 * is released at a stop too. Both paths are idempotent. Ktor's CIO threads come from `Dispatchers.IO` (daemon
 * threads), so even a missed stop could not keep the JVM alive; the OS releases the socket at exit.
 */
internal object EditorHostService {
    private var host: EditorHost? = null
    private var disableListener: Listener? = null
    private var packListener: Listener? = null

    /** Why there is no editor now; what `/tw omnigui editor` tells the player instead of a link. */
    enum class State {
        /** No start was attempted, or one ended before a decision: the initializer failed before reaching it. */
        NOT_STARTED,

        /** `editor.enabled` is false: the operator's choice. */
        DISABLED,

        /** Enabled but not serving: settings refused, port taken, a failure while building it. The log says why. */
        FAILED,
        RUNNING,
    }

    @Volatile
    var state: State = State.NOT_STARTED
        private set

    @Synchronized
    fun start(plugin: Plugin, packPlugins: Map<String, PackPlugin>) {
        stop()
        state = State.FAILED
        val file = plugin.dataFolder.toPath().resolve(EditorNames.SETTINGS_FILE)
        var warned = false
        val settings = try {
            // Every refusal of an enabled editor warns; a null without a warning is `editor.enabled: false`.
            EditorSettings.load(file, { warned = true; logger.warning(it) })
        } catch (failure: Exception) {
            // The parser's message quotes the file around the error, which may be the token line: not logged.
            logger.warning("[OmniGUI] ${EditorNames.SETTINGS_FILE} could not be read (${failure.javaClass.simpleName}): the editor stays off.")
            return
        }
        if (settings == null) {
            if (!warned) state = State.DISABLED
            return
        }

        var started: EditorHost? = null
        val api: EditorApi
        try {
            api = EditorApi.create(plugin, packPlugins)
            started = EditorHost(settings, api = api)
            started.start()
        } catch (failure: Exception) {
            started?.close()
            logger.log(Level.WARNING, "[OmniGUI] The editor host could not start on ${settings.bind}:${settings.port}: the editor stays off.", failure)
            return
        } catch (failure: LinkageError) {
            // A pack plugin whose classes vanished (disabled during startup) must not cost more than its own icons.
            started?.close()
            logger.log(Level.WARNING, "[OmniGUI] The editor host could not start: a plugin it reads is broken. The editor stays off.", failure)
            return
        }
        host = started
        state = State.RUNNING
        disableListener = stopWhenDisabled(plugin)
        packListener = refreshWhenPackRebuilt(plugin, api)
        logger.info("[OmniGUI] Editor host listening on ${settings.bind}:${settings.port}; open it with /tw ${EditorNames.COMMAND} ${EditorNames.SUBCOMMAND_EDITOR}.")
    }

    /** Releases the port; safe to call when nothing runs. */
    @Synchronized
    fun stop() {
        disableListener?.let(HandlerList::unregisterAll)
        disableListener = null
        packListener?.let(HandlerList::unregisterAll)
        packListener = null
        host?.close()
        host = null
        if (state == State.RUNNING) state = State.NOT_STARTED
    }

    /** A fresh one-time link whose session acts for [playerId] only, or null when the editor is off ([state] says why). */
    fun issueLink(playerId: UUID): String? = synchronized(this) { host }?.issueLink(playerId)

    /**
     * After `/iazip` the open editors read the rebuilt pack again. The ItemsAdder event is reached by name through the
     * plugin's own loader, and only when ItemsAdder is enabled (the probe of [GlyphLoadEvents]): absent, disabled or
     * too old, nothing is registered and the editor is reloaded by hand.
     */
    private fun refreshWhenPackRebuilt(plugin: Plugin, api: EditorApi): Listener {
        val listener = object : Listener {}
        GlyphLoadEvents.register(
            plugin,
            listener,
            onLoaded = {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        api.packRebuilt()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        logger.log(Level.WARNING, "[OmniGUI] The open editors could not be told about the rebuilt ItemsAdder pack.", failure)
                    }
                }
            },
            warn = { logger.info("[OmniGUI] The editor does not follow the ItemsAdder pack builds: reload its page after /iazip.") },
            events = listOf(ItemsAdderPackReader.PLUGIN to ItemsAdderCarrier.PACK_COMPRESSED_EVENT),
        )
        return listener
    }

    private fun stopWhenDisabled(plugin: Plugin): Listener {
        val listener = object : Listener {}
        // Explicit executor: no reflection over an anonymous class.
        val executor = EventExecutor { _, event -> if ((event as? PluginDisableEvent)?.plugin == plugin) stop() }
        Bukkit.getPluginManager().registerEvent(PluginDisableEvent::class.java, listener, EventPriority.MONITOR, executor, plugin)
        return listener
    }
}
