package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.reader.PackPlugin
import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.demo.StagingLock
import btcrenaud.gui.editor.assets.CustomAssetStore
import btcrenaud.gui.editor.pack.PackSettings
import btcrenaud.gui.resourcepack.adapters.StandaloneRPProvider
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import btcrenaud.gui.resourcepack.reader.PackItemId
import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bukkit.plugin.Plugin

/**
 * What the [EditorHost] needs from the rest of the extension: the socket [dispatcher], the [hub] of open sockets, the
 * textures and custom images its two read routes serve, and the upload of a custom image. The host itself knows no
 * Typewriter and no Bukkit; this is the seam a test replaces.
 */
internal class EditorApi(
    val dispatcher: EditorRequestDispatcher,
    val hub: EditorSessionHub,
    private val assets: EditorAssetBridgeService,
    private val pack: PackView,
    private val log: (String) -> Unit = { logger.info("[OmniGUI] $it") },
    /** Whether the player of a bound session may still edit; asked before each of its requests. */
    val access: EditorAccess = EditorAccess.Granted,
    /** Typewriter's material icons, already probed; [TypewriterIcons.absent] when the host has none. */
    val icons: TypewriterIcons = TypewriterIcons.absent(),
    /** The custom items of the pack plugins found at the start of the host; [PackItemIcons.absent] when there is none. */
    val packItems: PackItemIcons = PackItemIcons.absent(),
    /** The vanilla menu textures the server's pack replaces (the same instance as the dispatcher's). */
    private val vanilla: VanillaOverrides = VanillaOverrides.absent(),
) {
    /** The PNG of a pack glyph, or null. Reads the disk, off the Ktor thread; the provider availability comes from the global thread. */
    suspend fun texture(id: String): ByteArray? {
        val view = pack.view()
        return withContext(Dispatchers.IO) { assets.texture(view, id) }
    }

    /**
     * The pack plugin rebuilt its pack (`/iazip`): its item icons are read again, and every open editor reloads its
     * images and vanilla overrides through the existing `guiAssetsUpdate` push.
     */
    suspend fun packRebuilt() {
        packItems.forget()
        dispatcher.announceAssetChange()
    }

    /** The PNG of a custom image, or null. */
    suspend fun customAsset(name: String): ByteArray? = withContext(Dispatchers.IO) { assets.customAsset(name) }

    /** The PNG of a Typewriter material icon, or null. Reads the Typewriter jar, off the Ktor thread. */
    suspend fun materialIcon(id: MaterialIconId): ByteArray? = withContext(Dispatchers.IO) { icons.png(id) }

    /** The flat icon of a custom item of a pack plugin, or null. The lookup hops to the global thread and reads the disk off the Ktor one. */
    suspend fun itemTexture(id: PackItemId): ByteArray? = packItems.png(id)

    /** The PNG the server's pack puts in place of the vanilla texture [path] (one of [VanillaOverrides.PATH_BY_KEY]), or null. Reads the disk off the Ktor thread. */
    suspend fun vanillaTexture(path: String): ByteArray? = vanilla.texture(path)

    /**
     * Stores an uploaded PNG for [caller] and tells every open editor; the answer is the HTTP status and JSON of the
     * route. Leaves one audit line, like the socket's writes.
     */
    suspend fun storeCustomAsset(name: String, png: ByteArray, caller: EditorCaller): EditorAssetBridgeService.Upload {
        val upload = withContext(Dispatchers.IO) { assets.storeCustomAsset(name, png, log) }
        log("Editor audit: upload entry=${name.forLog()} by=${caller.auditName} result=${if (upload.status == 200) "ok" else "refused"}")
        // The image is stored whatever follows: a failed push only means other tabs refresh on their next request.
        if (upload.status == 200) {
            try {
                dispatcher.announceAssetChange()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                logger.warning("[OmniGUI] The editors were not told about the new image: ${failure.message}")
            }
        }
        return upload
    }

    companion object {
        /** The production wiring over the running Typewriter and server. */
        fun create(plugin: Plugin, packPlugins: Map<String, PackPlugin>): EditorApi {
            val globalThread = SchedulerGlobalThread(plugin)
            val assetsDir = assetsDir(plugin)
            // The editor lists the theme textures with the codepoint and texture id the pack gives them.
            val pack = PackView(GuiTitleTags.registry, globalThread, StandaloneRPProvider(assetsDir))
            val customAssets = CustomAssetStore(assetsDir)
            val assets = EditorAssetBridgeService(customAssets)
            val hub = EditorSessionHub()
            // [packPlugins] were resolved by the caller before this runs on the IO dispatcher: no request thread asks Bukkit.
            val vanilla = VanillaOverrides.discover(packPlugins)
            // Warmed on the first global tick: the first editor after a restart must not pay for it on the server thread.
            val vocabulary = EditorVocabularyService(globalThread).also { it.warmUp() }
            val dispatcher = EditorRequestDispatcher(
                pack = pack,
                entryBridge = EntryBridgeService(stagingLock = StagingLock.shared),
                assetBridge = assets,
                vocabulary = vocabulary,
                inGame = InGameTestService(plugin),
                hub = hub,
                vanilla = vanilla,
            )
            // Resolved here, once, on the thread that starts the host: no request thread ever asks Bukkit for the loader.
            val icons = TypewriterIcons(plugin.javaClass.classLoader)
            if (!icons.available) logger.info("[OmniGUI] Typewriter's material icons were not found in its jar: the editor shows placeholders.")
            // Same rule for the pack plugins: [packPlugins] were resolved by the caller before this runs on the IO dispatcher.
            val packItems = PackItemIcons.discover(globalThread, packPlugins)
            if (packItems.available) logger.info("[OmniGUI] The editor shows the icons of the custom items of the pack plugins found.")
            return EditorApi(dispatcher, hub, assets, pack, access = SchedulerEditorAccess(plugin), icons = icons, packItems = packItems, vanilla = vanilla)
        }

        /** The assets folder the GUI pack reads (`GuiConfigEntry.packAssetsFolder`, confined to the data folder), so an uploaded image ends up in the pack. */
        internal fun assetsDir(plugin: Plugin) =
            PackSettings.from(
                runCatching { Query.find<GuiConfigEntry>().firstOrNull() }.getOrNull(),
                plugin.dataFolder.toPath(),
            ) { logger.warning(it) }.assetsDir
    }
}
