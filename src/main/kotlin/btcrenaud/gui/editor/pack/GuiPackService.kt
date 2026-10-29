package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import btcrenaud.gui.editor.pack.carrier.GlyphLoadEvents
import btcrenaud.gui.editor.pack.carrier.ItemsAdderCarrier
import btcrenaud.gui.editor.pack.carrier.PackCarrier
import btcrenaud.gui.editor.pack.carrier.PackCarriers
import btcrenaud.gui.resourcepack.PluginProbe
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.adapters.CraftEngineRPAdapter
import btcrenaud.gui.resourcepack.adapters.ItemsAdderRPAdapter
import btcrenaud.gui.resourcepack.adapters.NexoRPAdapter
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import com.typewritermc.core.entries.Query
import com.typewritermc.core.interaction.InteractionContext
import com.typewritermc.engine.paper.extensions.placeholderapi.parsePlaceholders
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
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.Plugin
import java.io.IOException
import java.net.URI
import java.nio.file.Files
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
 * Every load gets its own, new host. When the rebuild of a load fails, the pack already on disk (the
 * one the previous load wrote) is published to that host and keeps being served, with its SHA-1; only
 * when there is none is nothing served. A build that a newer load has superseded writes and publishes
 * nothing.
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
        val onFramesPublished: () -> Unit,
        val carrier: PackCarrier?,
        val glyphs: List<ResourcePackProvider>,
        val selectCarrier: (PackSettings) -> PackCarrier?,
        val dispatch: (Plugin, String) -> Unit,
    ) {
        /** Holds the registrations for the moment ItemsAdder and CraftEngine have loaded their data. */
        val glyphReloads: Listener = object : Listener {}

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

        /**
         * Players who asked for the pack (they joined, or a `send_gui_pack` ran) before the first build
         * ended, with the context of the request: they get it when it does.
         */
        val waiting: MutableMap<UUID, InteractionContext> = ConcurrentHashMap()

        /** The pack the previous load left on disk, read at the start of the build; dropped once it is over. */
        @Volatile
        var onDisk: ByteArray? = null

        /** The pack can be sent at all: it is hosted (never so when a pack plugin carries it) and players know where to download it. */
        val canDeliver: Boolean get() = carrier == null && host != null && settings.packUri != null

        /** It is sent without being asked: at join, and to everyone when it changes. */
        val deliversOnJoin: Boolean get() = canDeliver && settings.sendOnJoin

        @Volatile
        var warnedUnavailable = false
    }

    /** A pack as players were last told to download it. */
    private data class Announced(val sha1: String, val uri: URI)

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
     * What the players online were last sent, kept across loads: a load whose pack is byte for byte the
     * previous one only needs to send it when it was not announced yet (hosting just turned on).
     */
    @Volatile
    private var announced: Announced? = null

    /** The prompt of a pack sent with no player action behind it (join, rebuild) has no context to read. */
    private val noContext = InteractionContext(emptyMap())

    /**
     * Builds the pack in the background, starts hosting if configured. Safe to call again: it restarts.
     * The returned job is the first build, which the caller may ignore.
     *
     * [onFramesPublished] runs on the build thread after each successful build, once the viewport frames
     * are replaced ([btcrenaud.gui.viewport.ViewportFrames.replace]): open menus whose title shows a
     * viewport need a repaint then. A failure in it is logged and does not fail the build.
     */
    @JvmOverloads
    fun start(plugin: Plugin, onFramesPublished: () -> Unit = {}): Job = startWith(plugin, { configured() }, onFramesPublished)

    /**
     * [start] with the configuration given, so a test needs no Typewriter. [selectCarrier] and [dispatch] swap out the
     * pack plugin and the console command, for what runs without a server; [adjust] changes the settings read.
     */
    @Synchronized
    internal fun startWith(
        plugin: Plugin,
        config: () -> GuiConfigEntry?,
        onFramesPublished: () -> Unit = {},
        selectCarrier: (PackSettings) -> PackCarrier? = GuiPackService::selectCarrier,
        dispatch: (Plugin, String) -> Unit = GuiPackService::scheduleConsoleCommand,
        adjust: (PackSettings) -> PackSettings = { it },
    ): Job {
        stop()
        val settings = adjust(PackSettings.from(config(), plugin.dataFolder.toPath()) { logger.warning(it) })
        val carrier = selectCarrier(settings)?.let { openCarrier(it, plugin, settings) }
        val host = if (carrier == null && settings.hostingEnabled) startHost(settings) else null
        if (carrier != null && settings.hostingEnabled) {
            logger.info("[GUI] ${carrier.name} ships the GUI resource pack: OmniGUI's own pack hosting stays off.")
        }
        val current = Running(
            plugin, settings, host, CoroutineScope(SupervisorJob() + Dispatchers.IO), onFramesPublished, carrier,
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
        if (Bukkit.getServer() != null) {
            Bukkit.getPluginManager().registerEvents(this, plugin)
            // Their glyphs load after they are enabled: read them again then, not only at the next build.
            try {
                GlyphLoadEvents.register(plugin, current.glyphReloads, onLoaded = {
                    current.scope.launch { if (running === current) refreshGlyphs(current) }
                })
            } catch (failure: IllegalPluginAccessException) {
                // The extension is being disabled: the pack is still built, the glyphs are read at that build.
                logger.warning("[GUI] The glyph reload events could not be registered: $failure")
            }
        }
        return current.scope.launch { rebuild(current) }
    }

    @Synchronized
    fun stop() {
        val current = running ?: return
        running = null
        HandlerList.unregisterAll(this)
        HandlerList.unregisterAll(current.glyphReloads)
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

    /** How many players wait for the first build to end; for the tests. */
    internal fun waitingCount(): Int = running?.waiting?.size ?: 0

    /** The port the running host listens on, or null when nothing is hosted. */
    internal fun hostPort(): Int? = running?.host?.port

    /** Whether the pack can be sent to a player now: hosted, and players know where to download it. */
    internal fun canDeliver(): Boolean = running?.canDeliver == true

    /**
     * Sends the pack to [player] (the `send_gui_pack` action), with the prompt resolved for them. It is
     * a no-op, with one warning per load, when the pack is not hosted or has no public address; and when
     * the first build is still running, the pack goes out when it ends. A pack plugin that carries the pack
     * sends it itself: nothing is sent here then either.
     */
    fun sendPack(player: Player, context: InteractionContext) = requestPack(player.uniqueId, context)

    /** [sendPack] for a player known by id: the player is looked up when the pack goes out. */
    internal fun requestPack(id: UUID, context: InteractionContext) {
        val current = running ?: return
        if (!current.canDeliver) {
            if (!current.warnedUnavailable) {
                current.warnedUnavailable = true
                val why = current.carrier?.let { "${it.name} carries the pack and sends it itself" }
                    ?: "the pack is not hosted or GuiConfigEntry.packPublicUrl is not set"
                logger.warning("[GUI] A send_gui_pack action ran, but $why: nothing is sent.")
            }
            return
        }
        whenBuilt(current, id, context) { deliverTo(current, id, context) }
    }

    /**
     * Bytes of the texture [id] (glyphs of the pack plugins, then the standalone assets of this load), for the
     * text contrast check; null when it is unknown or no load is running. Reads the disk: never from a game thread.
     */
    internal fun textureOf(id: String): ByteArray? {
        val current = running ?: return null
        return GuiTitleTags.registry.getGlyphTexture(id)
            ?: StandalonePackGenerator.standaloneRegistry(current.settings.assetsDir).getGlyphTexture(id)
    }

    /**
     * The zip OmniGUI itself builds for the players, or null when no load runs or a pack plugin carries the GUI content (the
     * plugin's pack is what players get then). Not a read of the disk: the file may not exist yet.
     */
    internal fun sentPackZip(): java.nio.file.Path? = running?.takeIf { it.carrier == null }?.settings?.outputZip

    /** Where the player of an id is found; replaced in tests, which have no server. */
    @Volatile
    internal var playerLookup: (UUID) -> Player? = Bukkit::getPlayer

    /**
     * Generates the pack with [settings] and hands it to [host]. Null when the generation failed or when
     * [isCurrent] turned false (a newer load took over): nothing is published then, and a failure leaves
     * the pack on disk as it was. The content goes to [carrier] too, when a pack plugin carries the pack.
     * The same registry rule as [start], without the server around it.
     */
    internal fun generate(
        settings: PackSettings,
        host: PackHostServer?,
        carrier: PackCarrier? = null,
        isCurrent: () -> Boolean = { true },
    ): StandalonePackGenerator.Generated? {
        val registry = ResourcePackRegistry().also { merged ->
            StandalonePackGenerator.standaloneRegistry(settings.assetsDir).getAllProviders().forEach(merged::register)
            GuiTitleTags.registry.getAllProviders().forEach(merged::register)
        }
        val generated = StandalonePackGenerator.generate(
            settings.assetsDir, settings.outputZip, registry, settings.pagesDir, settings.description, isCurrent,
            handOver = { content -> carrier?.publish(content) },
        ) ?: return null
        host?.publish(generated.zip)
        return generated
    }

    private fun rebuild(current: Running) {
        try {
            releaseItemsAdderFiles(current)
            // Until the rebuild is done the host serves what the previous load wrote, not a 503.
            publishOnDisk(current)
            refreshGlyphs(current)
            val generated = generate(current.settings, current.host, current.carrier) { running === current }
                ?: previousPack(current)
                ?: return current.waiting.clear() // nothing will be served: nobody is left waiting for a pack
            // A reload that came in during the build owns the next one.
            if (running !== current) return
            try {
                current.onFramesPublished()
            } catch (failure: Exception) {
                logger.warning("[GUI] Open menus could not be told about the new viewport frames: $failure")
            }
            val sha1 = current.host?.sha1() ?: PackHostServer.sha1Hex(generated.zip)
            current.sha1 = sha1
            val carrier = current.carrier
            if (carrier != null && generated.fingerprint != null) {
                current.published = generated.fingerprint
                val built = carrier.builtFingerprint()
                val owed = rebuildOwed.getAndSet(false)
                // shortcut: a zip unchanged on disk whose plugin state is unknown (a restart) was already asked for by an
                // earlier load; if the plugin built without it meanwhile, the admin runs the rebuild command.
                if (generated.changed || built != null || owed) current.cycle?.published(generated.fingerprint, built)
            }
            if (!current.canDeliver) return
            val uri = current.settings.packUri ?: return

            // Everyone online when the pack changed, or when it was never announced (hosting just turned on):
            // only for a pack that is sent without being asked...
            val version = Announced(sha1, uri)
            val everyone = if (current.deliversOnJoin && (generated.changed || announced != version)) {
                Bukkit.getOnlinePlayers().map { it.uniqueId }
            } else {
                emptyList()
            }
            if (current.deliversOnJoin) announced = version
            // ...and whoever asked while it was building (a join, or a send_gui_pack action), each of them
            // only if no handler took them first.
            val asked = current.waiting.keys.toList().mapNotNull { id -> current.waiting.remove(id)?.let { id to it } }.toMap()
            asked.forEach { (id, context) -> deliverTo(current, id, context) }
            everyone.filter { it !in asked }.forEach { deliverTo(current, it, noContext) }
        } finally {
            current.onDisk = null
            current.building = false
        }
    }

    /** Publishes the pack already on disk to the host of [current], if any, and remembers it for [previousPack]. */
    private fun publishOnDisk(current: Running) {
        val host = current.host ?: return
        val file = current.settings.outputZip
        val zip = try {
            if (Files.isRegularFile(file)) Files.readAllBytes(file) else null
        } catch (failure: IOException) {
            logger.warning("[GUI] The previous resource pack could not be read: $failure")
            null
        } ?: return
        current.onDisk = zip
        host.publish(zip)
    }

    /**
     * The generation failed: the pack [publishOnDisk] found (already served by the host), or null when
     * there is none. Not [StandalonePackGenerator.Generated.changed]: players already have it.
     */
    private fun previousPack(current: Running): StandalonePackGenerator.Generated? {
        if (running !== current) return null
        val zip = current.onDisk ?: return null
        logger.warning("[GUI] The resource pack could not be rebuilt: the one already on disk stays hosted.")
        return StandalonePackGenerator.Generated(zip, changed = false)
    }

    /**
     * A load where ItemsAdder does not carry the pack: the files an earlier load dropped in its folder are taken out,
     * so that it stops shipping them. Nothing is done when ItemsAdder is gone (its folder is not read any more). The
     * admin runs `iazip` for its pack to follow; a rebuild would send the pack again to every player online.
     */
    private fun releaseItemsAdderFiles(current: Running) {
        if (current.carrier is ItemsAdderCarrier) return
        val data = PluginProbe.dataFolder(ItemsAdderCarrier.PLUGIN_NAME) ?: return
        try {
            // The generator's monitor: the hand-over of an earlier load runs inside it, and must be over (and a newer one not started) first.
            val released = synchronized(StandalonePackGenerator) {
                running === current && ItemsAdderCarrier.release(ItemsAdderCarrier.contentRoot(data))
            }
            if (released) {
                logger.info("[GUI] The GUI files were taken out of ItemsAdder's contents/${ItemsAdderCarrier.CONTENT_FOLDER}: run /iazip so its pack follows.")
            }
        } catch (failure: IOException) {
            logger.warning("[GUI] The GUI files could not be taken out of ItemsAdder's folder: $failure")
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
        if (!current.deliversOnJoin) return
        val player = event.player
        whenBuilt(current, player.uniqueId, noContext) { send(current, player, noContext) }
    }

    /** Runs [send] once the pack of [current] is known: now, or when the first build ends. */
    private fun whenBuilt(current: Running, id: UUID, context: InteractionContext, send: () -> Unit) {
        if (current.sha1 == null) {
            if (!current.building) return
            // Add first, then look again: a build that ends in between would otherwise miss this player.
            current.waiting[id] = context
            if (current.sha1 == null || current.waiting.remove(id) == null) return
        }
        send()
    }

    private fun deliverTo(current: Running, id: UUID, context: InteractionContext) {
        playerLookup(id)?.let { sendLater(current, it, context) }
    }

    @EventHandler
    fun onPluginEnable(event: PluginEnableEvent) = packPluginChanged(event.plugin)

    @EventHandler
    fun onPluginDisable(event: PluginDisableEvent) = packPluginChanged(event.plugin)

    /** A pack plugin came or went: the way the pack travels may change, so the load starts again, outside the event. */
    private fun packPluginChanged(changed: Plugin) {
        val current = running ?: return
        if (changed === current.plugin || changed.name !in PackCarriers.PLUGIN_NAMES) return
        // At shutdown every plugin is disabled in turn: scheduling for a disabled extension throws, and a restart would bind the host again.
        if (!current.plugin.isEnabled) return
        Bukkit.getGlobalRegionScheduler().run(current.plugin) { _ ->
            if (running === current && current.plugin.isEnabled) {
                startWith(current.plugin, { configured() }, current.onFramesPublished, current.selectCarrier, current.dispatch)
            }
        }
    }

    private fun sendLater(current: Running, player: Player, context: InteractionContext) {
        player.scheduler.run(current.plugin, { _ -> send(current, player, context) }, null)
    }

    private fun send(current: Running, player: Player, context: InteractionContext) {
        val uri = current.settings.packUri ?: return
        val sha1 = current.sha1 ?: return
        if (!player.isOnline) return
        try {
            val prompt = PackDelivery.prompt(current.settings.prompt.get(player, context)) { it.parsePlaceholders(player) }
            player.sendResourcePacks(PackDelivery.request(uri, sha1, prompt, current.settings.required))
        } catch (failure: Exception) {
            logger.warning("[GUI] Could not send the resource pack to ${player.name}: $failure")
        }
    }

    private fun startHost(settings: PackSettings): PackHostServer? = try {
        PackHostServer.start(settings.bindAddress, settings.port, settings.hostLimits).also {
            logger.info("[GUI] Resource pack hosting listens on ${settings.bindAddress}:${it.port}.")
        }
    } catch (failure: IOException) {
        logger.warning("[GUI] Resource pack hosting could not start on ${settings.bindAddress}:${settings.port}: $failure")
        null
    } catch (failure: IllegalArgumentException) {
        // A port outside 0..65535 or an address that is not an IP: the pack is still built and written.
        logger.warning("[GUI] Resource pack hosting could not start on ${settings.bindAddress}:${settings.port}: $failure")
        null
    }

    private fun configured(): GuiConfigEntry? =
        runCatching { Query.find<GuiConfigEntry>().firstOrNull() }.getOrNull()
}
