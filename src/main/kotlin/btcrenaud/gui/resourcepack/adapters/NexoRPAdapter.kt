package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.PluginProbe
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.SheetGrid
import btcrenaud.gui.resourcepack.font.GuiTextFontCache
import btcrenaud.gui.resourcepack.reader.DecodablePngFiles
import btcrenaud.gui.resourcepack.reader.DirectoryPackFiles
import com.typewritermc.engine.paper.logger

/**
 * Bridges Nexo's glyphs to the GUI: the glyphs a title may carry, measured as the client measures them, and the
 * glyph sheets.
 *
 * API: Nexo 1.29.1 (javap), `NexoPlugin.instance().fontManager().glyphs()` and `Glyph` (`id`, `texture`, `height`,
 * `unicodes`); docs https://docs.nexomc.com/configuration/glyphs. Nexo is only touched, through
 * [NexoGlyphReader], once it is found enabled, so the class loads and works without it.
 *
 * Like [CraftEngineRPAdapter], [getGlyphs] and [getSheetGrids] answer from a snapshot that [refresh] builds.
 *
 * @param declarations the glyphs Nexo loaded; injectable so the scan runs without Nexo.
 * @param declaredTexture bytes of a `<namespace>:<path>` texture; by default read from Nexo's `pack` folder.
 */
class NexoRPAdapter internal constructor(
    private val declarations: () -> List<BitmapGlyphScan.Declaration>,
    private val declaredTexture: (String) -> ByteArray?,
) : ResourcePackProvider {

    constructor() : this({ NexoGlyphReader.read() }, ::readNexoTexture)

    override val providerId = "nexo"
    override val displayName = "Nexo"
    override val priority = 50

    private class Snapshot(val glyphs: List<GlyphInfo>, val files: Map<String, BitmapGlyphScan.ScannedFile>)

    @Volatile
    private var snapshot = Snapshot(emptyList(), emptyMap())

    override fun isAvailable(): Boolean = PluginProbe.enabled(PLUGIN_NAME)

    override fun getGlyphs(): Collection<GlyphInfo> = snapshot.glyphs

    override fun getSheetGrids(): Map<String, SheetGrid> =
        snapshot.files.values.filter { it.grid.isSheet }.associate { it.file to it.grid }

    override fun refresh() {
        val scan = try {
            BitmapGlyphScan.scan(declarations(), declaredTexture)
        } catch (failure: Exception) {
            logger.warning("[GUI] Nexo glyph enumeration failed: $failure")
            return
        }
        if (scan.unreadable > 0) {
            logger.warning("[GUI] Nexo: ${scan.unreadable} glyph texture(s) could not be read, left out of the title measure.")
        }
        snapshot = Snapshot(scan.glyphs, scan.files)
    }

    /** The glyph is cell (0, 0): serving the whole sheet would squash it into the cell of the glyph. Reads the disk. */
    override fun getGlyphTexture(glyphId: String): ByteArray? {
        val glyph = snapshot.files[glyphId] ?: return null
        return runCatching { declaredTexture(glyph.file)?.let(glyph.grid::firstCell) }
            .onFailure { logger.warning("[GUI] Nexo glyph texture lookup failed for '$glyphId': ${it.message}") }
            .getOrNull()
    }

    override fun getGlyphWidths(): Map<Int, Int> = GuiTextFontCache.getAllGlyphWidths()

    /** The first cell of every glyph of the snapshot, as the editor lists them. */
    override fun getAssets(): Collection<AssetInfo> =
        snapshot.glyphs.filter { it.id in snapshot.files }
            .map { AssetInfo(it.id, it.name, it.path, "\\u%04X".format(it.unicode.code)) }

    private companion object {
        const val PLUGIN_NAME = "Nexo"
    }
}

private fun readNexoTexture(declaredFile: String): ByteArray? = readNexoTexture(PluginProbe.dataFolder("Nexo"), declaredFile)

/** Largest glyph bitmap read: bytes of the file and pixels of a side (a 4096 x 4096 raster is 64 MiB decoded); more is not a glyph. */
private const val MAX_GLYPH_BYTES = 8 * 1024 * 1024
private const val MAX_GLYPH_SIDE = 4096

/**
 * Texture `<namespace>:<path>` from the `pack` folder of the Nexo data folder [dataFolder]
 * (`assets/<namespace>/textures/<path>.png`, Nexo's SOURCE tree: the glyph bitmaps the admin dropped, which its
 * obfuscation never renames), or null when it is not there, is a link leaving the data folder, is too large or is not a
 * PNG ImageIO decodes. The namespace of a key without one is `minecraft`, as Nexo prints it (`minecraft:required/exit.png`).
 */
internal fun readNexoTexture(dataFolder: java.nio.file.Path?, declaredFile: String): ByteArray? {
    if (dataFolder == null) return null
    val namespace = declaredFile.substringBefore(':', "minecraft")
    val relative = declaredFile.substringAfter(':').removeSuffix(".png")
    val pack = dataFolder.resolve("pack")
    return DecodablePngFiles(DirectoryPackFiles(pack, confinedTo = dataFolder), MAX_GLYPH_SIDE).use {
        it.read("assets/$namespace/textures/$relative.png", MAX_GLYPH_BYTES)
    }
}
