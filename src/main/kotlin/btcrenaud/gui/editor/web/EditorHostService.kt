package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.reader.PackPlugin
import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import java.util.UUID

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

    @Synchronized
    fun start(plugin: Plugin, packPlugins: Map<String, PackPlugin>) {
        stop()
        val file = plugin.dataFolder.toPath().resolve(EditorNames.SETTINGS_FILE)
        val settings = try {
            EditorSettings.load(file, logger::warning)
        } catch (failure: Exception) {
            // The parser's message quotes the file around the error, which may be the token line: not logged.
            logger.warning("[OmniGUI] ${EditorNames.SETTINGS_FILE} could not be read (${failure.javaClass.simpleName}): the editor stays off.")
            null
        } ?: return

        val started = EditorHost(settings, api = EditorApi.create(plugin, packPlugins))
        try {
            started.start()
        } catch (failure: Exception) {
            started.close()
            logger.warning("[OmniGUI] The editor host could not listen on ${settings.bind}:${settings.port} (${failure.message}): the editor stays off.")
            return
        }
        host = started
        disableListener = stopWhenDisabled(plugin)
        logger.info("[OmniGUI] Editor host listening on ${settings.bind}:${settings.port}; open it with /tw ${EditorNames.COMMAND} ${EditorNames.SUBCOMMAND_EDITOR}.")
    }

    /** Releases the port; safe to call when nothing runs. */
    @Synchronized
    fun stop() {
        disableListener?.let(HandlerList::unregisterAll)
        disableListener = null
        host?.close()
        host = null
    }

    /** A fresh one-time link whose session acts for [playerId] only, or null when the editor is off. */
    fun issueLink(playerId: UUID): String? = synchronized(this) { host }?.issueLink(playerId)

    private fun stopWhenDisabled(plugin: Plugin): Listener {
        val listener = object : Listener {}
        // Explicit executor: no reflection over an anonymous class.
        val executor = EventExecutor { _, event -> if ((event as? PluginDisableEvent)?.plugin == plugin) stop() }
        Bukkit.getPluginManager().registerEvent(PluginDisableEvent::class.java, listener, EventPriority.MONITOR, executor, plugin)
        return listener
    }
}
