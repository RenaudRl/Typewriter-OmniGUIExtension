package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.PluginProbe
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.SheetGrid
import btcrenaud.gui.resourcepack.font.CraftEnginePackRoots
import btcrenaud.gui.resourcepack.font.GuiTextFontCache
import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Bridges CraftEngine's font system to the GUI: the glyphs a title may carry, measured as the client
 * measures them, and the glyph sheets.
 *
 * CraftEngine is reached by reflection and only after [isAvailable] says it is enabled, so the class loads
 * and works without it. Targets the CraftEngine API 26.9 ([net.momirealms.craftengine.core.font.FontManager]
 * `loadedBitmapImages()` and `offsetFont()`, [net.momirealms.craftengine.core.font.BitmapImage]).
 *
 * [getGlyphs] and [getSheetGrids] answer from a snapshot that [refresh] builds: a title asks for them on a
 * game thread, where reading the textures is not allowed. Nothing is in the snapshot before the first [refresh].
 *
 * @param bitmapImages `FontManager.loadedBitmapImages()`; injectable so the scan runs without CraftEngine.
 * @param offsets codepoint of every offset (shift) character of CraftEngine, with its signed advance.
 * @param declaredTexture bytes of a `<namespace>:<path>` texture declared by a `BitmapImage`; by default read
 * from the pack roots of the installed CraftEngine.
 */
class CraftEngineRPAdapter(
    private val bitmapImages: () -> Map<*, *> = ::loadCraftEngineBitmapImages,
    private val offsets: () -> Map<Int, Int> = ::loadCraftEngineOffsets,
    declaredTexture: ((String) -> ByteArray?)? = null,
) : ResourcePackProvider {

    private val readTexture: (String) -> ByteArray? = declaredTexture ?: CraftEnginePackRoots::readDeclaredTexture

    override val providerId = "craftengine"
    override val displayName = "CraftEngine"
    override val priority = 100

    /** What [refresh] read: the glyphs, and by glyph id the texture and cut they come from. */
    private class Snapshot(val glyphs: List<GlyphInfo>, val files: Map<String, BitmapGlyphScan.ScannedFile>) {
        companion object {
            val EMPTY = Snapshot(emptyList(), emptyMap())
        }
    }

    @Volatile
    private var snapshot = Snapshot.EMPTY

    private var cachedAssets: List<AssetInfo>? = null
    private var lastScanTime = 0L

    /** Cache for reflective method lookups to avoid repeated resolution. */
    private val methodCache = ConcurrentHashMap<String, Method>()

    override fun isAvailable(): Boolean = PluginProbe.enabled(PLUGIN_NAME)

    // ─── Glyphs ───────────────────────────────────────────────────────────────

    override fun getGlyphs(): Collection<GlyphInfo> = snapshot.glyphs

    override fun getSheetGrids(): Map<String, SheetGrid> =
        snapshot.files.values.filter { it.grid.isSheet }.associate { it.file to it.grid }

    /**
     * Measures every image of CraftEngine with the client's own rule ([BitmapGlyphWidth]), cell by cell,
     * and every offset character with its offset. An image whose texture cannot be read is left out and
     * counted in one warning: measuring it with a guess would shift the whole line it sits in.
     */
    override fun refresh() {
        val declarations = ArrayList<BitmapGlyphScan.Declaration>()
        scanBitmapImages { image, id, name ->
            val rows = image.read("rows") as Int
            val columns = image.read("columns") as Int
            val cells = List(rows) { row -> List(columns) { column -> image.codepointAt(row, column) } }
            declarations += BitmapGlyphScan.Declaration(id, name, image.read("file") as String, image.read("height") as Int, cells)
        }.onFailure { logger.warning("[GUI] CraftEngine glyph enumeration failed: ${it.message}") }
        val scan = BitmapGlyphScan.scan(declarations, readTexture)

        val glyphs = ArrayList(scan.glyphs)
        runCatching { offsets() }
            .onFailure { logger.warning("[GUI] CraftEngine offset characters unreadable: ${it.message}") }
            .getOrDefault(emptyMap())
            .forEach { (codepoint, advance) ->
                if (codepoint in 1..Char.MAX_VALUE.code) {
                    glyphs += GlyphInfo("$OFFSET_ID_PREFIX$codepoint", "shift $advance", "", codepoint.toChar(), advance, 0, advance)
                }
            }

        if (scan.unreadable > 0) {
            logger.warning("[GUI] CraftEngine: ${scan.unreadable} glyph texture(s) could not be read, left out of the title measure.")
        }
        snapshot = Snapshot(glyphs, scan.files)
    }

    /**
     * The glyph is cell (0, 0): serving the whole sheet would squash it into the cell of the glyph.
     * Reads the texture: never from a game thread.
     */
    override fun getGlyphTexture(glyphId: String): ByteArray? {
        val glyph = snapshot.files[glyphId] ?: return null
        return runCatching { readTexture(glyph.file)?.let(glyph.grid::firstCell) }
            .onFailure { logger.warning("[GUI] CraftEngine glyph texture lookup failed for '$glyphId': ${it.message}") }
            .getOrNull()
    }

    // ─── Glyph widths ─────────────────────────────────────────────────────────

    override fun getGlyphWidths(): Map<Int, Int> = GuiTextFontCache.getAllGlyphWidths()

    // ─── Assets ───────────────────────────────────────────────────────────────

    override fun getAssets(): Collection<AssetInfo> {
        val now = System.currentTimeMillis()
        cachedAssets?.takeIf { now - lastScanTime < ASSET_CACHE_MS }?.let { return it }
        lastScanTime = now

        val assets = ArrayList<AssetInfo>()
        scanBitmapImages { image, id, name ->
            val codepoint = image.codepointAt(0, 0)
            // Past the base plane the escape needs 5-6 digits, which the editor reads back.
            assets += AssetInfo(id, name, image.read("file") as String, if (codepoint > 0xFFFF) "\\u%X".format(codepoint) else "\\u%04X".format(codepoint))
        }.onFailure { logger.warning("[GUI] CraftEngine asset enumeration failed: ${it.message}") }
        cachedAssets = assets
        logger.info("[GUI] CraftEngine: ${assets.size} assets loaded")
        return assets
    }

    // ─── Shared scanning logic ────────────────────────────────────────────────

    /** Calls [visit] for every image CraftEngine loaded; an image that cannot be read is skipped. */
    private fun scanBitmapImages(visit: (image: Any, id: String, name: String) -> Unit): Result<Unit> = runCatching {
        for ((key, bitmapImage) in bitmapImages()) {
            val keyString = key.toString()
            val name = keyString.substringAfterLast(":").substringAfterLast("/").ifEmpty { keyString }
            val id = if (':' in keyString) keyString else "craftengine:$keyString"
            runCatching { visit(bitmapImage!!, id, name) }
        }
    }

    /** Calls the public no-arg accessor [name] of this BitmapImage, resolving the method once per class. */
    private fun Any.read(name: String): Any? =
        javaClass.let { type -> methodCache.computeIfAbsent("${type.name}#$name") { type.getMethod(name) } }.invoke(this)

    private fun Any.codepointAt(row: Int, column: Int): Int =
        javaClass.getMethod("codepointAt", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(this, row, column) as Int

    private companion object {
        const val PLUGIN_NAME = "CraftEngine"
        const val OFFSET_ID_PREFIX = "craftengine:offset:"
        const val ASSET_CACHE_MS = 30_000L
    }
}

private const val CRAFT_ENGINE_CLASS = "net.momirealms.craftengine.core.plugin.CraftEngine"

/**
 * `CraftEngine.instance().fontManager()`, by reflection (compile-only dependency, absent when the plugin is).
 *
 * @param loader the class loader of the CraftEngine plugin (by default the one the server holds for it): the
 * extension's own loader does not see CraftEngine's classes. `null` means CraftEngine is not enabled.
 */
internal fun craftEngineFontManager(
    loader: ClassLoader? = Bukkit.getPluginManager().getPlugin("CraftEngine")?.javaClass?.classLoader,
): Any {
    val craftEngine = Class.forName(CRAFT_ENGINE_CLASS, false, loader ?: error("CraftEngine is not enabled"))
    return craftEngine.getMethod("fontManager").invoke(craftEngine.getMethod("instance").invoke(null))
}

/** `FontManager.loadedBitmapImages()`. */
private fun loadCraftEngineBitmapImages(): Map<*, *> =
    craftEngineFontManager().let { it.javaClass.getMethod("loadedBitmapImages").invoke(it) as Map<*, *> }

/**
 * The offset characters of `FontManager.offsetFont()`, by codepoint, with their advance: 1 to 15 pixels one by
 * one, then 16, 32, 48, 64, 128 and 256 (`POS_n` forward, `NEG_n` backward). None: offsets are disabled.
 */
private fun loadCraftEngineOffsets(): Map<Int, Int> {
    val fontManager = craftEngineFontManager()
    val font = fontManager.javaClass.getMethod("offsetFont").invoke(fontManager) ?: return emptyMap()
    val type = font.javaClass
    val offsets = HashMap<Int, Int>()

    fun add(character: Any?, advance: Int) {
        val text = character as? String ?: return
        if (text.codePointCount(0, text.length) == 1) offsets[text.codePointAt(0)] = advance
    }
    for (size in listOf(16, 32, 48, 64, 128, 256)) {
        add(type.getField("POS_$size").get(font), size)
        add(type.getField("NEG_$size").get(font), -size)
    }
    val positive = type.getField("positiveOffsets").get(font) as Array<*>
    val negative = type.getField("negativeOffsets").get(font) as Array<*>
    for (pixels in 1 until minOf(positive.size, negative.size)) {
        add(positive[pixels], pixels)
        add(negative[pixels], -pixels)
    }
    return offsets
}
