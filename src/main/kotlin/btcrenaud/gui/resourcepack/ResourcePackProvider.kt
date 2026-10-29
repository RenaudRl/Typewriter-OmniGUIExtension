package btcrenaud.gui.resourcepack

/**
 * Abstraction layer for resource pack font/glyph providers.
 *
 * Implementations can wrap CraftEngine, ItemsAdder, Nexo, or serve
 * standalone assets from the filesystem. The registry merges all
 * available providers by priority.
 */
interface ResourcePackProvider {
    /** Unique identifier, e.g. "craftengine", "itemsadder", "nexo", "standalone" */
    val providerId: String

    /** Human-readable name for logging and status display */
    val displayName: String

    /**
     * Priority for conflict resolution. Higher priority providers
     * win when two claim the same glyph/asset id.
     *
     * Recommended ranges:
     *  - 100: primary RP plugin (CraftEngine)
     *  - 50:  secondary RP plugins (ItemsAdder, Nexo)
     *  - 10:  fallback standalone provider
     */
    val priority: Int

    /** Whether this provider is currently available (plugin loaded, directory exists, etc.) */
    fun isAvailable(): Boolean

    /**
     * All font glyphs this provider can serve.
     *
     * Called while a title is rendered, on a game thread: it answers from what [refresh] last read,
     * never from the disk or from a scan of the plugin.
     */
    fun getGlyphs(): Collection<GlyphInfo>

    /**
     * Cut of the glyph textures that hold several cells, by declared path (`file` of a font provider,
     * for example `grades:font/grades/rank_emerald.png`). A single-cell texture is not listed.
     *
     * The GUI pack reads it back for a title glyph moved to another height: without the cut it would
     * make one cell of the whole sheet ([SheetGrid]). Empty by default: a provider that does not
     * describe its sheets keeps the single-cell behaviour.
     */
    fun getSheetGrids(): Map<String, SheetGrid> = emptyMap()

    /**
     * Reads the plugin again (glyphs, sheets) into what [getGlyphs] and [getSheetGrids] answer from.
     * Reads the disk: never call it from a game thread. Nothing to do by default.
     */
    fun refresh() {}

    /** Raw PNG bytes for a glyph texture by its id */
    fun getGlyphTexture(glyphId: String): ByteArray?

    /** Unicode codepoint -> pixel width map for text measurement */
    fun getGlyphWidths(): Map<Int, Int>

    /** Flat asset list matching the format expected by the web editor */
    fun getAssets(): Collection<AssetInfo>
}

/**
 * A glyph of a pack: [width] is the width of what it draws, in GUI pixels.
 *
 * [advance] is how far the client moves the cursor after it, when that is not simply `width + 1`: a
 * bitmap glyph advances by its opaque width plus one pixel of spacing, an offset (shift) character by
 * exactly its offset, negative included. Null: `width + 1`.
 */
data class GlyphInfo(
    val id: String,
    val name: String,
    val path: String,
    val unicode: Char,
    val width: Int,
    val height: Int,
    val advance: Int? = null,
)

data class AssetInfo(
    val id: String,
    val name: String,
    val path: String,
    val unicode: String
)
