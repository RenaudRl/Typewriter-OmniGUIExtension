package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.Plugin
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the life of the GUI resource pack for the length of one load of the extension: builds it
 * ([StandalonePackGenerator]), publishes the viewport frames, hosts it ([PackHostServer]) and sends it
 * to players ([PackDelivery]).
 *
 * [start] runs at every load and reload of the extension (Typewriter reloads re-initialize it, and
 * publishing a page reloads Typewriter): the pack is rebuilt then, off the game threads, from the
 * published pages. A reload also replaces the viewport frames, which live in memory only.
 *
 * L3 hook: the Standalone pack is built from a registry that also sees every provider registered in
 * [GuiTitleTags.registry]. The CraftEngine, Nexo and ItemsAdder providers will not call
 * [StandalonePackGenerator] but take the [btcrenaud.gui.editor.assets.GuiPackAssembler] content and
 * inject it into their own pack; hosting and delivery below then stay off for them.
 *
 * Folia: delivery uses the player's own scheduler, but [Bukkit.getOnlinePlayers] is read from an I/O
 * thread; the extension targets Paper, so that is left as is.
 */
object GuiPackService : Listener {

    /** One load of the extension: what [start] set up and [stop] tears down. */
    private class Running(
        val plugin: Plugin,
        val settings: PackSettings,
        val host: PackHostServer?,
        val scope: CoroutineScope,
        val onFramesPublished: () -> Unit,
    ) {
        /** SHA-1 of the pack being hosted; null until the first build succeeds. */
        @Volatile
        var sha1: String? = null

        /** False once the first build is over, whatever its outcome. */
        @Volatile
        var building = true

        /** Players who joined before the first build ended: they get the pack when it does. */
        val waiting: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

        val delivers: Boolean get() = host != null && settings.sendOnJoin && settings.packUri != null
    }

    @Volatile
    private var running: Running? = null

    /**
     * Builds the pack in the background, starts hosting if configured. Safe to call again: it restarts.
     * The returned job is the first build, which the caller may ignore.
     *
     * [onFramesPublished] runs on the build thread after each successful build, once the viewport frames
     * are replaced ([btcrenaud.gui.viewport.ViewportFrames.replace]): open menus whose title shows a
     * viewport need a repaint then. A failure in it is logged and does not fail the build.
     */
    @JvmOverloads
    fun start(plugin: Plugin, onFramesPublished: () -> Unit = {}): Job {
        stop()
        val settings = PackSettings.from(configured(), plugin.dataFolder.toPath()) { logger.warning(it) }
        val host = if (settings.hostingEnabled) startHost(settings) else null
        val current = Running(plugin, settings, host, CoroutineScope(SupervisorJob() + Dispatchers.IO), onFramesPublished)
        running = current
        if (current.delivers) Bukkit.getPluginManager().registerEvents(this, plugin)
        return current.scope.launch { rebuild(current) }
    }

    fun stop() {
        val current = running ?: return
        running = null
        HandlerList.unregisterAll(this)
        current.scope.cancel()
        current.host?.close()
        current.waiting.clear()
    }

    /**
     * Generates the pack with [settings] and hands it to [host]. Null when the generation failed (the
     * previous pack stays hosted). The same registry rule as [start], without the server around it.
     */
    internal fun generate(settings: PackSettings, host: PackHostServer?): StandalonePackGenerator.Generated? {
        val registry = ResourcePackRegistry().also { merged ->
            StandalonePackGenerator.standaloneRegistry(settings.assetsDir).getAllProviders().forEach(merged::register)
            GuiTitleTags.registry.getAllProviders().forEach(merged::register)
        }
        val generated = StandalonePackGenerator.generate(
            settings.assetsDir, settings.outputZip, registry, settings.pagesDir, settings.description,
        ) ?: return null
        host?.publish(generated.zip)
        return generated
    }

    private fun rebuild(current: Running) {
        try {
            val generated = generate(current.settings, current.host) ?: return
            // A reload that came in during the build owns the next one.
            if (running !== current) return
            try {
                current.onFramesPublished()
            } catch (failure: Exception) {
                logger.warning("[GUI] Open menus could not be told about the new viewport frames: $failure")
            }
            current.sha1 = PackHostServer.sha1Hex(generated.zip)
            if (!current.delivers) return
            val recipients = if (generated.changed) Bukkit.getOnlinePlayers().toList() else emptyList()
            // Joined players who were waiting for the pack, then everyone online when it changed.
            (recipients.map { it.uniqueId }.toSet() + current.waiting).forEach { id ->
                current.waiting.remove(id)
                Bukkit.getPlayer(id)?.let { sendLater(current, it) }
            }
        } finally {
            current.building = false
        }
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val current = running ?: return
        val player = event.player
        if (current.sha1 == null) {
            if (!current.building) return
            // Add first, then look again: a build that ends in between would otherwise miss this player.
            current.waiting += player.uniqueId
            if (current.sha1 == null || !current.waiting.remove(player.uniqueId)) return
        }
        send(current, player)
    }

    private fun sendLater(current: Running, player: Player) {
        player.scheduler.run(current.plugin, { _ -> send(current, player) }, null)
    }

    private fun send(current: Running, player: Player) {
        val uri = current.settings.packUri ?: return
        val sha1 = current.sha1 ?: return
        if (!player.isOnline) return
        try {
            player.sendResourcePacks(PackDelivery.request(uri, sha1, current.settings.prompt, current.settings.required))
        } catch (failure: Exception) {
            logger.warning("[GUI] Could not send the resource pack to ${player.name}: $failure")
        }
    }

    private fun startHost(settings: PackSettings): PackHostServer? = try {
        PackHostServer.start(settings.bindAddress, settings.port).also {
            logger.info("[GUI] Resource pack hosting listens on ${settings.bindAddress}:${it.port}.")
        }
    } catch (failure: IOException) {
        logger.warning("[GUI] Resource pack hosting could not start on ${settings.bindAddress}:${settings.port}: $failure")
        null
    } catch (failure: IllegalArgumentException) {
        // A port outside 0..65535 or an unusable address: the pack is still built and written.
        logger.warning("[GUI] Resource pack hosting could not start on ${settings.bindAddress}:${settings.port}: $failure")
        null
    }

    private fun configured(): GuiConfigEntry? =
        runCatching { Query.find<GuiConfigEntry>().firstOrNull() }.getOrNull()
}
