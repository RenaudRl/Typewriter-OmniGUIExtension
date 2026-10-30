package btcrenaud.gui

import btcrenaud.gui.services.*
import btcrenaud.gui.api.MenuViewSupport
import btcrenaud.gui.editor.api.ButtonTypeContribution
import btcrenaud.gui.editor.api.ButtonTypeRegistry
import btcrenaud.gui.editor.api.GuiButtonTypeProvider
import btcrenaud.gui.editor.api.GuiStateProvider
import btcrenaud.gui.editor.api.GuiStateRegistry
import btcrenaud.gui.editor.pack.GuiPackService
import btcrenaud.gui.editor.web.EditorHostService
import btcrenaud.gui.editor.web.PackItemIcons
import btcrenaud.gui.editor.validation.MenuValidationService
import btcrenaud.gui.editor.validation.StartupMenuValidation
import btcrenaud.gui.inventory.ExtendedInventoryPacketService
import btcrenaud.gui.inventory.LiveTitlePacketService
import com.typewritermc.core.extension.Initializable
import com.typewritermc.core.extension.annotations.Singleton
import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import org.koin.java.KoinJavaComponent
import java.util.logging.Level
import btcrenaud.gui.migration.OpenGuiPageMigrator
import btcrenaud.gui.resourcepack.font.TextAlphabets
import btcrenaud.gui.entries.GuiLeaderboardEntry
import btcrenaud.gui.entries.GuiLeaderboardPopulationEntry
import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.entry.AssetManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Singleton
object Initializer : Initializable {
    override suspend fun initialize() {
        val plugin: Plugin = Bukkit.getPluginManager().getPlugin("Typewriter")
            ?: return

        // One-shot conversion of pages authored before schema v2. Installations that have already
        // been converted carry a marker, so this costs a single file check and nothing else.
        val migratedPages = withContext(Dispatchers.IO) {
            OpenGuiPageMigrator.migrateOnce(plugin.dataFolder, logger)
        }
        if (migratedPages > 0) {
            // Typewriter loads its Library before extension initializers, so the objects held in
            // memory right now were built from the pre-migration files. Asking for the reload is
            // the operator's call: dispatching it here reloaded every other extension as a side
            // effect of ours, on a path that only ever runs once.
            logger.warning(
                "[OmniGUI] Converted $migratedPages page file(s) to schema v2 after Typewriter had " +
                    "already read them. Run `/typewriter reload` once so the converted menus replace " +
                    "the versions currently held in memory.",
            )
        }

        // Layout types are auto-discovered by the engine's AlgebraicSerializationFactory
        // No explicit registration needed.

        LeaderboardPopulationStore.initialize(
            plugin = plugin,
            assetManager = KoinJavaComponent.get(AssetManager::class.java),
            entries = Query.find<GuiLeaderboardEntry>().toList(),
            artifacts = Query.find<GuiLeaderboardPopulationEntry>().toList(),
        )

        MenuSessionService.initialize(plugin)
        ExtendedInventoryPacketService.initialize()
        if (!LiveTitlePacketService.initialize()) {
            logger.info(
                "[GUI] PacketEvents is not available: open menus keep the title they were opened with " +
                    "(a changed title is not sent as legacy text, which would lose its fonts).",
            )
        }
        DragAndDropService.initialize(plugin)
        ScrollInputService.initialize(plugin)

        // Text alphabets of <gui_line> are read off the game threads, so the first title that opens
        // finds them in memory (the Vanilla one is embedded and needs no read).
        TextAlphabets.warmUp(TextAlphabets.configured())
        // The validation runs off the game threads, where reading an alphabet from disk is allowed.
        MenuValidationService.textAlphabetAvailable = { TextAlphabets.find(it) != null }
        // Textures of the pack registry for the text contrast check, read off the game threads like the alphabets.
        MenuValidationService.textureLoader = GuiPackService::textureOf

        // The GUI resource pack: title fonts, nine-patch bitmaps and viewport sheets are built from the
        // published pages in the background, and the viewport frames the titles read are published
        // once the pack is written.
        // A menu whose title shows a viewport follows its frames: once they are published, its title is resent.
        // A pack plugin that is absent, disabled or broken must cost its own part only, never the editor below:
        // on the L7 bench ItemsAdder disabled itself during startup and its closed class loader threw from here.
        isolated("the GUI resource pack") {
            GuiPackService.start(plugin, onFramesPublished = MenuSessionService::refreshTitleFollowers)
        }

        // The web editor host (off by default, gui_editor.yml): reads its file and binds off the game threads.
        // The plugin manager is asked here, before the hop to the IO dispatcher: no IO thread calls Bukkit.
        isolated("the web editor") {
            val packPlugins = PackItemIcons.resolvePlugins()
            withContext(Dispatchers.IO) { EditorHostService.start(plugin, packPlugins) }
        }

        // Register GUI state providers (discovered via Koin)
        try {
            val stateProviders = KoinJavaComponent.getKoin().getAll<GuiStateProvider>()
            stateProviders.forEach { provider ->
                GuiStateRegistry.register(provider)
                logger.info("[GUI] Registered state provider: ${provider.providerId}")
            }
        } catch (exception: Exception) {
            logger.log(Level.SEVERE, "[GUI] Collecting the state providers of the extensions was interrupted", exception)
        }

        registerViewTabButtonType()

        // Button types are declared by the extensions that handle them (Koin singletons), so the
        // validation pass below can tell an unknown type from one it simply cannot judge.
        collectButtonTypeProviders()

        // Deferred by one tick, and the button-type sweep is REDONE right before. Other extensions
        // contribute theirs from THEIR own initializer, in an order that is not ours to assume: the
        // sweep above only sees those already initialized. Deferring the validation alone changed
        // nothing — the registry stayed frozen on that partial snapshot, and the pass cried
        // "unknown type" over hundreds of perfectly valid slots.
        Bukkit.getGlobalRegionScheduler().runDelayed(plugin, { _ ->
            collectButtonTypeProviders()
            CoroutineScope(Dispatchers.IO).launch {
                StartupMenuValidation.run(plugin.dataFolder, logger)
            }
        }, 1L)
    }

    /**
     * Runs one part of the start-up so that its failure is logged and the next parts still run. A [LinkageError] is
     * caught too: it is what a plugin whose classes vanished throws, not a failure of the JVM.
     */
    internal inline fun isolated(part: String, block: () -> Unit) {
        try {
            block()
        } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (failure: Exception) {
            logger.log(Level.WARNING, "[GUI] $part could not start; the rest of OmniGUI goes on", failure)
        } catch (failure: LinkageError) {
            logger.log(Level.WARNING, "[GUI] $part could not start (a plugin it reads is broken); the rest of OmniGUI goes on", failure)
        }
    }

    /**
     * Sweeps the button-type contributions present in Koin AT THIS INSTANT.
     *
     * Safe to call repeatedly: registering the same contribution twice is a no-op, which is what
     * lets a later call pick up the extensions initialized after this one.
     */
    private fun collectButtonTypeProviders() {
        try {
            registerContributionsOf(KoinJavaComponent.getKoin().getAll<GuiButtonTypeProvider>())
        } catch (exception: Exception) {
            logger.log(
                Level.SEVERE,
                "[GUI] Collecting the button types of the extensions was interrupted: valid types will be seen as unknown",
                exception,
            )
        }
    }

    /**
     * Registers what each provider contributes. A provider that throws is reported (its class is the only
     * identity it has before it answers) and skipped: the others still register.
     */
    internal fun registerContributionsOf(providers: Collection<GuiButtonTypeProvider>) {
        providers.forEach { provider ->
            try {
                provider.contributions().forEach { ButtonTypeRegistry.register(it) }
            } catch (exception: Exception) {
                logger.log(
                    Level.SEVERE,
                    "[GUI] The button types of provider '${provider.javaClass.name}' could not be collected " +
                        "and were skipped",
                    exception,
                )
            }
        }
    }

    /**
     * `view:<id>` belongs to the base, not to an extension: any menu that carries views may place one.
     * Free-form, since the view ids are the menu's own.
     */
    internal fun registerViewTabButtonType() {
        ButtonTypeRegistry.register(
            ButtonTypeContribution(
                extensionId = VIEW_TABS_EXTENSION_ID,
                displayName = "View tabs",
                prefix = MenuViewSupport.VIEW_TAB_PREFIX,
                types = emptyList(),
                freeForm = true,
            )
        )
    }

    /** Id of the view-tab contribution; part of the registry contract, so it never changes once released. */
    internal const val VIEW_TABS_EXTENSION_ID = "GUI-Views"

    override suspend fun shutdown() {
        // First: releases the editor port before anything it may call is stopped (also stopped when Typewriter is disabled).
        EditorHostService.stop()
        LeaderboardPopulationStore.shutdown()
        MenuSessionService.shutdown()
        ExtendedInventoryPacketService.shutdown()
        LiveTitlePacketService.shutdown()
        // Unregister too, or every extension reload leaves a stale listener from the old,
        // closed classloader — which then NoClassDefFoundErrors on every inventory event.
        DragAndDropService.shutdown()
        ScrollInputService.shutdown()
        TextAlphabets.shutdown()
        GuiPackService.stop()
        ButtonTypeRegistry.unregister(VIEW_TABS_EXTENSION_ID)
    }
}
