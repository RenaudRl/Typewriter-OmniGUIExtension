package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.assets.PngHeader
import btcrenaud.gui.editor.pack.GuiPackService
import btcrenaud.gui.resourcepack.reader.PackFiles
import btcrenaud.gui.resourcepack.reader.PackPlugin
import btcrenaud.gui.resourcepack.reader.PackReader
import btcrenaud.gui.resourcepack.reader.PackReaders
import btcrenaud.gui.resourcepack.reader.ZipPackFiles
import com.google.gson.JsonObject
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The vanilla menu textures (`assets/minecraft/textures/gui/container/<name>.png`) as the server's resource pack replaces
 * them, for the `fetchVanillaOverrides` request and `GET /vanilla-textures?path=`: the editor paints a menu with the
 * texture the player sees, not with the one of the Mojang client.
 *
 * Sources, first one that holds a usable PNG wins, in the order the client stacks the packs it is sent:
 *  1. the pack OmniGUI sends itself (its Standalone zip), only while OmniGUI is the one that sends it. It is re-sent when
 *     it changes, so it is the last pack added to the client's stack, and a stacked pack hides the ones under it. When a
 *     pack plugin carries the GUI content, that content is inside the plugin's pack (source 2) and this source is off;
 *  2. the packs of CraftEngine, Nexo and ItemsAdder ([PackReaders] order, that of the automatic pack choice), read by the
 *     same [PackFiles] as the item icons: fixed folders and archives, links refused, one entry read at a time.
 *
 * Only the modern path `gui/container/<name>` is looked up (`gui/book` for the book): the client does not read the pre-1.20.2
 * `gui/<name>`, so a pack that still has one does not repaint anything in game.
 *
 * No path comes from the client: [texture] answers only a path of [PATH_BY_KEY]. Reads block on the disk and run on the
 * IO dispatcher; no Bukkit API is called here (the pack plugins' API is not needed to read their files).
 */
internal class VanillaOverrides(private val sources: List<Source>) {

    /** A pack to look in: [open] builds its files for one request (closed after it), or null when it has none now. */
    class Source(val name: String, val open: () -> PackFiles?)

    private val readFailureReported: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** `{"overrides":{<key>:<path>},"success":true}`: the keys of the editor the pack replaces; a key absent is not replaced. */
    suspend fun overridesJson(): String {
        val found = withContext(Dispatchers.IO) { lookup(PATH_BY_KEY.values) }
        val overrides = JsonObject()
        for ((key, path) in PATH_BY_KEY) if (path in found) overrides.addProperty(key, path)
        return JsonObject().apply {
            add("overrides", overrides)
            addProperty("success", true)
        }.toString()
    }

    /** The PNG the pack replaces [path] with, or null when it replaces nothing or [path] is not one of [PATH_BY_KEY]. */
    suspend fun texture(path: String): ByteArray? {
        if (!isAllowed(path)) return null
        return withContext(Dispatchers.IO) { lookup(listOf(path))[path] }
    }

    private fun lookup(paths: Collection<String>): Map<String, ByteArray> {
        val found = LinkedHashMap<String, ByteArray>()
        for (source in sources) {
            if (found.size == paths.size) break
            try {
                source.open()?.use { files ->
                    for (path in paths) if (path !in found) read(files, path)?.let { found[path] = it }
                }
                readFailureReported.remove(source.name) // it reads again: the next failure is news
            } catch (failure: IOException) {
                reportReadFailure(source, failure)
            }
        }
        return found
    }

    /** The PNG of a texture path, or null: absent, over [MAX_PNG_BYTES], not a PNG, or announcing more than [PngHeader.MAX_SIDE] pixels a side. */
    private fun read(files: PackFiles, path: String): ByteArray? =
        files.read("assets/minecraft/textures/$path.png", MAX_PNG_BYTES)?.takeIf { PngHeader.dimensions(it)?.withinLimits == true }

    /** Once per source until it reads again: a damaged pack.zip would otherwise log one line per request. */
    private fun reportReadFailure(source: Source, failure: IOException) {
        if (!readFailureReported.add(source.name)) return
        logger.warning("[OmniGUI] The ${source.name} pack could not be read for the editor's menu textures: ${failure.message} (further failures are not logged until it reads again.)")
    }

    companion object {
        /** Above the size of a hand-painted menu texture (a 256 x 256 background is a few KiB), far below a decoded raster bomb. */
        const val MAX_PNG_BYTES = 256 * 1024

        /** The key of the editor (`ContainerMeta.texture`, in `model/container.ts`) to the path of the texture, relative to `assets/minecraft/textures/`, without extension. */
        val PATH_BY_KEY: Map<String, String> = listOf(
            "generic_54", "shulker_box", "dispenser", "hopper", "furnace", "anvil", "brewing_stand", "enchanting_table", "grindstone",
            "stonecutter", "cartography_table", "loom", "beacon", "smithing", "crafting_table", "villager",
        ).associate { "$it.png" to "gui/container/$it" } + ("book.png" to "gui/book")

        private val ALLOWED_PATHS: Set<String> = PATH_BY_KEY.values.toSet()

        /** True only for a path of [PATH_BY_KEY]: no other string, whatever it looks like, reaches a file. */
        fun isAllowed(path: String): Boolean = path in ALLOWED_PATHS

        fun absent() = VanillaOverrides(emptyList())

        /** The pack OmniGUI sends, then the packs of the plugins in [plugins] (see [PackItemIcons.resolvePlugins]). */
        fun discover(plugins: Map<String, PackPlugin>): VanillaOverrides =
            VanillaOverrides(listOf(standalone()) + PackReaders.discover(plugins::get).map(::pluginSource))

        internal fun standalone() = Source("OmniGUI") {
            GuiPackService.sentPackZip()?.let { zip -> ZipPackFiles(zip, confinedTo = zip.toAbsolutePath().parent) }
        }

        internal fun pluginSource(reader: PackReader) = Source(reader.pluginName, reader::files)
    }
}
