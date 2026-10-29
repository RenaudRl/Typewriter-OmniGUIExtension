package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import btcrenaud.gui.editor.pack.carrier.PackCarrier
import btcrenaud.gui.editor.pack.carrier.PackCarriers
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.adapters.CraftEngineRPAdapter
import btcrenaud.gui.resourcepack.adapters.ItemsAdderRPAdapter
import btcrenaud.gui.resourcepack.adapters.NexoRPAdapter
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.logger
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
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
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.event.server.PluginEnableEvent
import org.bukkit.plugin.Plugin
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the life of the GUI resource pack for the length of one load of the extension: builds it
 * ([StandalonePackGenerator]), publishes the viewport frames, and gets it to the players, one of two ways.
 *
 *  - A pack plugin that is installed (CraftEngine, Nexo, ItemsAdder; [PackCarriers]) takes the GUI content into
 *    its own pack through a [PackCarrier], and asks to rebuild when the content changed ([PackRebuildCycle]).
 *    It distributes the pack: OmniGUI neither hosts nor sends anything then.
 *  - Otherwise the Standalone pack is hosted ([PackHostServer]) and sent to players ([PackDelivery]).
 *
 * [start] runs at every load and reload of the extension (Typewriter reloads re-initialize it, and
 * publishing a page reloads Typewriter): the pack is rebuilt then, off the game threads, from the
 * published pages. A reload also replaces the viewport frames, which live in memory only. A pack plugin that
 * is enabled or disabled later restarts the load, so the right way is picked again.
 *
 * The glyphs of the three pack plugins are registered in [GuiTitleTags.registry] for the length of the load, so
 * titles and pack know their advances whichever way the pack travels.
 *
 * Folia: delivery uses the player's own scheduler and the rebuild command the global region scheduler, but
 * [Bukkit.getOnlinePlayers] is read from an I/O thread; the extension targets Paper, so that is left as is.
 */
object GuiPackService : Listener {

    /** One load of the extension: what [start] set up and [stop] tears down. */
    private class Running(
        val plugin: Plugin,
        val settings: PackSettings,
        val host: PackHostServer?,
        val scope: CoroutineScope,
        val carrier: PackCarrier?,
        val glyphs: List<ResourcePackProvider>,
        val selectCarrier: (PackSettings) -> PackCarrier?,
        val dispatch: (Plugin, String) -> Unit,
    ) {
        /** Decides what to do about the pack plugin's pack; null with no carrier. */
        var cycle: PackRebuildCycle? = null

        /** Fingerprint of the content last handed to the carrier. */
        @Volatile
        var published: String? = null

        /** SHA-1 of the pack being hosted; null until the first build succeeds. */
        @Volatile
        var sha1: String? = null

        /** False once the first build is over, whatever its outcome. */
        @Volatile
        var building = true

        /** Players who joined before the first build ended: they get the pack when it does. */
        val waiting: MutableSet<UUID> = ConcurrentHashMap.newKeySet()

        val delivers: Boolean get() = carrier == null && host != null && settings.sendOnJoin && settings.packUri != null
    }

    @Volatile
    private var running: Running? = null

    /** Ticks a rebuild command waits, so that the changes of one reload ask for a single rebuild. */
    private const val REBUILD_DELAY_TICKS = 100L // shortcut: not configurable, an internal grouping delay

    /** One console command at a time is waiting: later requests ride on it (it merges the latest content). */
    private val rebuildScheduled = AtomicBoolean(false)

    /** The console command waiting for its delay, cancelled by [stop]. */
    @Volatile
    private var scheduledRebuild: ScheduledTask? = null

    /**
     * Set when [stop] cancelled a rebuild command that had not run yet: the next load, which would find the pack
     * unchanged on disk and think an earlier load asked for it, must ask again.
     */
    private val rebuildOwed = AtomicBoolean(false)

    /**
     * Builds the pack in the background, starts hosting if configured. Safe to call again: it restarts.
     * The returned job is the first build, which the caller may ignore.
     */
    fun start(plugin: Plugin): Job = start(plugin, ::selectCarrier, ::scheduleConsoleCommand)

    /**
     * [start] with the pack plugin and the console command swapped out, for what runs without a server;
     * [adjust] changes the settings read from the configuration.
     */
    internal fun start(
        plugin: Plugin,
        selectCarrier: (PackSettings) -> PackCarrier?,
        dispatch: (Plugin, String) -> Unit,
        adjust: (PackSettings) -> PackSettings = { it },
    ): Job {
        stop()
        val settings = adjust(PackSettings.from(configured(), plugin.dataFolder.toPath()) { logger.warning(it) })
        val carrier = selectCarrier(settings)?.let { openCarrier(it, plugin, settings) }
        val host = if (carrier == null && settings.hostingEnabled) startHost(settings) else null
        if (carrier != null && settings.hostingEnabled) {
            logger.info("[GUI] ${carrier.name} ships the GUI resource pack: OmniGUI's own pack hosting stays off.")
        }
        val current = Running(
            plugin, settings, host, CoroutineScope(SupervisorJob() + Dispatchers.IO), carrier,
            listOf(CraftEngineRPAdapter(), NexoRPAdapter(), ItemsAdderRPAdapter()), selectCarrier, dispatch,
        )
        if (carrier != null) {
            current.cycle = PackRebuildCycle(
                settings.rebuildAutomatically, carrier.rebuildCommand,
                { requestRebuild(current, carrier) }, { logger.warning(it) },
            )
        }
        running = current
        current.glyphs.forEach(GuiTitleTags.registry::register)
        // No server to register on in the unit tests.
        if (Bukkit.getServer() != null) Bukkit.getPluginManager().registerEvents(this, plugin)
        return current.scope.launch { rebuild(current) }
    }

    fun stop() {
        val current = running ?: return
        running = null
        HandlerList.unregisterAll(this)
        scheduledRebuild?.let { task ->
            scheduledRebuild = null
            if (task.cancel() == ScheduledTask.CancelledState.CANCELLED_BY_CALLER) rebuildOwed.set(true)
            rebuildScheduled.set(false)
        }
        current.glyphs.forEach { GuiTitleTags.registry.unregister(it.providerId) }
        current.carrier?.close()
        current.scope.cancel()
        current.host?.close()
        current.waiting.clear()
    }

    /**
     * Generates the pack with [settings], hands the content to [carrier] and the zip to [host]. Null when the
     * generation failed (the previous pack stays hosted). The same registry rule as [start], without the server around it.
     */
    internal fun generate(settings: PackSettings, host: PackHostServer?, carrier: PackCarrier? = null): StandalonePackGenerator.Generated? {
        val registry = ResourcePackRegistry().also { merged ->
            StandalonePackGenerator.standaloneRegistry(settings.assetsDir).getAllProviders().forEach(merged::register)
            GuiTitleTags.registry.getAllProviders().forEach(merged::register)
        }
        val generated = StandalonePackGenerator.generate(
            settings.assetsDir, settings.outputZip, registry, settings.pagesDir, settings.description,
            handOver = { content -> carrier?.publish(content) },
        ) ?: return null
        host?.publish(generated.zip)
        return generated
    }

    private fun rebuild(current: Running) {
        try {
            refreshGlyphs(current)
            val generated = generate(current.settings, current.host, current.carrier) ?: return
            // A reload that came in during the build owns the next one.
            if (running !== current) return
            current.sha1 = PackHostServer.sha1Hex(generated.zip)
            val carrier = current.carrier
            if (carrier != null && generated.fingerprint != null) {
                current.published = generated.fingerprint
                val built = carrier.builtFingerprint()
                val owed = rebuildOwed.getAndSet(false)
                // shortcut: a zip unchanged on disk whose plugin state is unknown (a restart) was already asked for by an
                // earlier load; if the plugin built without it meanwhile, the admin runs the rebuild command.
                if (generated.changed || built != null || owed) current.cycle?.published(generated.fingerprint, built)
            }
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

    /** Reads again the glyphs of the pack plugins that are enabled. */
    private fun refreshGlyphs(current: Running) {
        for (provider in current.glyphs) {
            if (!provider.isAvailable()) continue
            try {
                provider.refresh()
            } catch (failure: Exception) {
                logger.warning("[GUI] ${provider.displayName} glyphs could not be read: $failure")
            } catch (failure: LinkageError) {
                // The plugin is enabled but lacks a class the reader was written for (an older version).
                logger.warning("[GUI] ${provider.displayName} glyphs could not be read: $failure")
            }
        }
    }

    /** The pack plugin built a pack: is the GUI content in it, and its glyphs may have changed. */
    private fun onBuilt(carrier: PackCarrier) {
        val current = running?.takeIf { it.carrier === carrier } ?: return
        current.cycle?.built(current.published, carrier.builtFingerprint())
        current.scope.launch { refreshGlyphs(current) }
    }

    private fun requestRebuild(current: Running, carrier: PackCarrier) {
        logger.info("[GUI] The GUI resource pack changed: asking ${carrier.name} to rebuild its pack ('${carrier.rebuildCommand}').")
        current.dispatch(current.plugin, carrier.rebuildCommand)
    }

    /** Runs [command] as the console, on the global region scheduler, once the delay is over; one at a time. */
    private fun scheduleConsoleCommand(plugin: Plugin, command: String) {
        if (!rebuildScheduled.compareAndSet(false, true)) return
        scheduledRebuild = Bukkit.getGlobalRegionScheduler().runDelayed(plugin, { _ ->
            scheduledRebuild = null
            rebuildScheduled.set(false)
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command)
        }, REBUILD_DELAY_TICKS)
    }

    /** [carrier] listening to its plugin, or null when it cannot (the plugin lacks what this was written for). */
    private fun openCarrier(carrier: PackCarrier, plugin: Plugin, settings: PackSettings): PackCarrier? = try {
        carrier.open(plugin, settings.outputZip) { onBuilt(carrier) }
        carrier
    } catch (failure: LinkageError) {
        logger.warning("[GUI] ${carrier.name} is enabled but its API is not the expected one ($failure): the Standalone pack is used.")
        null
    } catch (failure: ReflectiveOperationException) {
        logger.warning("[GUI] ${carrier.name} is enabled but its API is not the expected one ($failure): the Standalone pack is used.")
        null
    }

    /** The carrier of the configured provider; null (Standalone) when none, or when the plugin lacks the events it needs. */
    private fun selectCarrier(settings: PackSettings): PackCarrier? =
        PackCarriers.create(PackCarriers.resolve(settings.provider, warn = { logger.warning(it) }), warn = { logger.warning(it) })

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val current = running ?: return
        if (!current.delivers) return
        val player = event.player
        if (current.sha1 == null) {
            if (!current.building) return
            // Add first, then look again: a build that ends in between would otherwise miss this player.
            current.waiting += player.uniqueId
            if (current.sha1 == null || !current.waiting.remove(player.uniqueId)) return
        }
        send(current, player)
    }

    @EventHandler
    fun onPluginEnable(event: PluginEnableEvent) = packPluginChanged(event.plugin)

    @EventHandler
    fun onPluginDisable(event: PluginDisableEvent) = packPluginChanged(event.plugin)

    /** A pack plugin came or went: the way the pack travels may change, so the load starts again, outside the event. */
    private fun packPluginChanged(changed: Plugin) {
        val current = running ?: return
        if (changed === current.plugin || changed.name !in PackCarriers.PLUGIN_NAMES) return
        Bukkit.getGlobalRegionScheduler().run(current.plugin) { _ ->
            if (running === current) start(current.plugin, current.selectCarrier, current.dispatch)
        }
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
