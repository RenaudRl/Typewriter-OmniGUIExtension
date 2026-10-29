package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.PluginProbe
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.font.GuiTextFontCache
import com.typewritermc.engine.paper.logger

/**
 * Bridges ItemsAdder's font images to the GUI: the glyphs a title may carry, at the width ItemsAdder reports.
 *
 * API: ItemsAdder API 4.0.17 through [ItemsAdderGlyphReader], only once ItemsAdder is found enabled, so the class
 * loads and works without it. The API gives no texture path nor sheet cut: [getGlyphTexture] has nothing to serve
 * and [getSheetGrids] stays empty, so a glyph of ItemsAdder moved to another height is read as one cell.
 *
 * Like [CraftEngineRPAdapter], [getGlyphs] answers from a snapshot that [refresh] builds.
 *
 * @param images the font images ItemsAdder loaded; injectable so the scan runs without ItemsAdder.
 */
class ItemsAdderRPAdapter internal constructor(
    private val images: () -> List<ItemsAdderGlyphReader.Image>,
) : ResourcePackProvider {

    constructor() : this({ ItemsAdderGlyphReader.read() })

    override val providerId = "itemsadder"
    override val displayName = "ItemsAdder"
    override val priority = 50

    @Volatile
    private var snapshot: List<GlyphInfo> = emptyList()

    override fun isAvailable(): Boolean = PluginProbe.enabled(PLUGIN_NAME)

    override fun getGlyphs(): Collection<GlyphInfo> = snapshot

    override fun refresh() {
        snapshot = try {
            images()
                // Only the base plane fits GlyphInfo.unicode.
                .filter { it.unicode in 1..Char.MAX_VALUE.code && !Character.isSurrogate(it.unicode.toChar()) }
                .map { GlyphInfo(it.id, it.id.substringAfter(':'), "", it.unicode.toChar(), it.width, it.height) }
        } catch (failure: Exception) {
            logger.warning("[GUI] ItemsAdder glyph enumeration failed: $failure")
            return
        }
    }

    override fun getGlyphTexture(glyphId: String): ByteArray? = null

    override fun getGlyphWidths(): Map<Int, Int> = GuiTextFontCache.getAllGlyphWidths()

    override fun getAssets(): Collection<AssetInfo> =
        snapshot.map { AssetInfo(it.id, it.name, it.path, "\\u%04X".format(it.unicode.code)) }

    private companion object {
        const val PLUGIN_NAME = "ItemsAdder"
    }
}
