package btcrenaud.gui.editor.assets

import btcrenaud.gui.resourcepack.SheetGrid
import btcrenaud.gui.resourcepack.font.GuiLineSpec
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.kyori.adventure.key.Key

/**
 * Assembles the fonts of the GUI pack, with no side effect: every `gui:*` font and its providers,
 * plus the list of providers left out with their reason.
 *
 * An invalid provider is never written. The client does not ignore it: it drops the whole font
 * that holds it (`FontManager`, since 1.20). Rules replayed here, read in the 26.3 client:
 *  - `file` must be a valid texture identifier ([TextureIds]);
 *  - `ascent` must not exceed `height` (`BitmapProvider$Definition.validate`).
 *
 * Nothing here writes a file: the pack generators call [build] and write the result.
 */
object GuiFontSet {

    /** Provider compiled by the web editor for a title glyph (`_compiled_font_providers`). */
    data class CompiledProvider(val file: String, val char: String, val ascent: Int, val height: Int)

    data class Rejected(val file: String, val reason: String)

    data class Result(val fonts: Map<Key, JsonArray>, val rejected: List<Rejected>)

    /** A line font requested by a `<gui_line>`: the alphabet [alphabet] ([baseProviders]) at ascent [ascent]. */
    data class LineFont(val alphabet: Key, val ascent: Int, val baseProviders: JsonArray)

    /**
     * @param customProviders providers dropped by hand in `assets/font/<name>.json`, for [GuiFonts.GLYPHS].
     * @param compiled compiled providers of the published titles, grouped by height.
     * @param lines line fonts of the `<gui_line>` of the published titles ([GuiFonts.line]).
     */
    fun build(
        customProviders: List<JsonObject>,
        compiled: Collection<CompiledProvider>,
        lines: Collection<LineFont> = emptyList(),
    ): Result {
        val fonts = LinkedHashMap<Key, JsonArray>()
        val rejected = mutableListOf<Rejected>()

        fonts[GuiFonts.SPACE] = MagicDigitFontGenerator.generateFontJson().getAsJsonArray("providers")

        val glyphs = JsonArray()
        customProviders.forEach(glyphs::add)
        if (!glyphs.isEmpty) fonts[GuiFonts.GLYPHS] = glyphs

        val seen = HashSet<String>()
        for (provider in compiled) {
            if (!seen.add("${provider.file}|${provider.ascent}|${provider.char}")) continue
            val json = bitmap(provider.file, provider.char, provider.ascent, provider.height, rejected) ?: continue
            fonts.getOrPut(GuiFonts.ascent(provider.ascent)) { JsonArray() }.add(json)
        }

        for (line in lines.distinctBy { it.alphabet to it.ascent }) {
            val font = GuiFonts.line(line.alphabet, line.ascent)
            val derived = deriveLine(line.baseProviders, line.ascent)
            derived.rejected.mapTo(rejected) { it.copy(file = "${it.file} (font ${font.asString()})") }
            // With no bitmap left (all rejected) the font would draw nothing: it is not written.
            if (derived.providers.any { it is JsonObject && isBitmap(it) }) fonts[font] = derived.providers
        }

        return Result(fonts, rejected)
    }

    /**
     * [result] where every compiled provider of a glyph sheet ([grids], by `file`) keeps the
     * split of that sheet.
     *
     * [build] writes a compiled provider as ONE cell: for a 28 x 112 sheet split into 16 rows, the
     * client scaled the whole image by `height / 112`, a 2 px line instead of the 28 x 7 glyph the
     * editor and the compiler assume. The glyph stays cell (0, 0) under its character; the other
     * cells are empty (`\u0000`, the client's filler). A provider that is not a single cell is left as is.
     */
    fun withSheetGrids(result: Result, grids: Map<String, SheetGrid>): Result {
        if (grids.isEmpty()) return result
        val fonts = result.fonts.mapValues { (_, providers) ->
            JsonArray().also { regridded -> providers.forEach { regridded.add(withGrid(it, grids)) } }
        }
        return result.copy(fonts = fonts)
    }

    private fun withGrid(provider: JsonElement, grids: Map<String, SheetGrid>): JsonElement {
        val bitmap = provider as? JsonObject ?: return provider
        if (!isBitmap(bitmap)) return provider
        val grid = grids[bitmap.get("file")?.takeIf { it.isJsonPrimitive }?.asString] ?: return provider
        val rows = bitmap.get("chars")?.takeIf { it.isJsonArray }?.asJsonArray ?: return provider
        val char = rows.singleOrNull()?.takeIf { it.isJsonPrimitive }?.asString ?: return provider
        if (char.codePointCount(0, char.length) != 1) return provider

        val columns = grid.columns.coerceAtLeast(1)
        val emptyRow = EMPTY_CELL.repeat(columns)
        return bitmap.deepCopy().apply {
            add("chars", JsonArray().apply {
                add(char + EMPTY_CELL.repeat(columns - 1))
                repeat(grid.rows.coerceAtLeast(1) - 1) { add(emptyRow) }
            })
        }
    }

    /** Glyph-less cell of a `bitmap` provider (client value). */
    private const val EMPTY_CELL = "\u0000"

    data class Derived(val providers: JsonArray, val rejected: List<Rejected>)

    /**
     * The providers of [base] for a text whose top sits at ascent [ascent].
     *
     * Each `bitmap` has its ascent shifted by `ascent - ref`, `ref` being the ascent of the provider
     * that defines `A` (otherwise of the first `bitmap`): the text moves up or down as a block, its
     * relative layout stays that of the alphabet. The other providers (`space`...) are copied as is.
     * A `bitmap` whose ascent would exceed its height is dropped: the client would drop the font.
     */
    fun deriveLine(base: JsonArray, ascent: Int): Derived {
        val bitmaps = base.mapNotNull { (it as? JsonObject)?.takeIf { provider -> isBitmap(provider) } }
        val reference = (bitmaps.firstOrNull { definesCapitalA(it) } ?: bitmaps.firstOrNull())?.let { intOf(it, "ascent", 0) }
        val delta = if (reference == null) 0 else ascent - reference

        val providers = JsonArray()
        val rejected = mutableListOf<Rejected>()
        for (element in base) {
            val provider = (element as? JsonObject)?.deepCopy() ?: continue
            if (!isBitmap(provider)) {
                providers.add(provider)
                continue
            }
            val shifted = intOf(provider, "ascent", 0) + delta
            val height = intOf(provider, "height", DEFAULT_BITMAP_HEIGHT)
            if (shifted > height) {
                val file = provider.get("file")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                rejected += Rejected(file, "ascent $shifted greater than height $height")
                continue
            }
            provider.addProperty("ascent", shifted)
            providers.add(provider)
        }
        return Derived(providers, rejected)
    }

    /**
     * The highest line ascent for which [deriveLine] drops no bitmap of [base]: beyond it, the client
     * would drop the font and the server removes it. The editor warns with it (`textAlphabetMaxAscent`).
     * Same unit as the ascent of a `<gui_line>`.
     *
     * The rule is not copied: [deriveLine] is probed, monotonic in `ascent`. Null if no limit exists
     * in the probed range (no bitmap, or bound not reached) or if [base] is already refused at the bottom.
     */
    fun maxLineAscent(base: JsonArray): Int? {
        fun keepsEveryBitmap(ascent: Int) = deriveLine(base, ascent).rejected.isEmpty()
        var highestKept = -LINE_ASCENT_PROBE
        var lowestRefused = LINE_ASCENT_PROBE
        if (!keepsEveryBitmap(highestKept) || keepsEveryBitmap(lowestRefused)) return null
        while (lowestRefused - highestKept > 1) {
            val middle = (highestKept + lowestRefused) / 2
            if (keepsEveryBitmap(middle)) highestKept = middle else lowestRefused = middle
        }
        return highestKept
    }

    /** Half-range probed by [maxLineAscent]: far beyond any realistic bitmap height. */
    private const val LINE_ASCENT_PROBE = 256

    private fun isBitmap(provider: JsonObject) = provider.get("type")?.takeIf { it.isJsonPrimitive }?.asString == "bitmap"

    private fun definesCapitalA(provider: JsonObject) =
        provider.get("chars")?.takeIf { it.isJsonArray }?.asJsonArray?.any { it.isJsonPrimitive && it.asString.contains('A') } == true

    private fun intOf(provider: JsonObject, name: String, default: Int) =
        provider.get(name)?.takeIf { it.isJsonPrimitive }?.asInt ?: default

    /** Height of a `bitmap` provider that declares none (client value). */
    private const val DEFAULT_BITMAP_HEIGHT = 8

    /**
     * The `<gui_line>` of an entry's titles, once per (alphabet, ascent) pair: what the pack must
     * generate for them to show.
     */
    fun linesOf(entry: JsonObject): List<GuiLineSpec> =
        GuiLineSpec.titles(entry).flatMap { (_, title) -> GuiLineSpec.findIn(title) }
            .distinctBy { it.alphabet to it.ascent }

    /**
     * The compiled providers carried by an entry (`_compiled_font_providers`), as the web editor
     * writes them. A malformed element (no `file` or `char`) is ignored; ascent 7 / height 8 by
     * default, the baseline of the vanilla text.
     */
    fun compiledOf(entry: JsonObject): List<CompiledProvider> {
        val compiled = entry.get("_compiled_font_providers")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return compiled.mapNotNull { element ->
            val provider = element as? JsonObject ?: return@mapNotNull null
            val file = provider.get("file")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            val char = provider.get("char")?.takeIf { it.isJsonPrimitive }?.asString?.let(::unescape) ?: return@mapNotNull null
            val ascent = provider.get("ascent")?.takeIf { it.isJsonPrimitive }?.asInt ?: 7
            val height = provider.get("height")?.takeIf { it.isJsonPrimitive }?.asInt ?: 8
            CompiledProvider(file, char, ascent, height)
        }
    }

    /** Why the client would refuse this provider, or null if it is acceptable. */
    fun rejectionOf(file: String, char: String, ascent: Int, height: Int): String? = when {
        !TextureIds.isValid(file) -> "invalid texture identifier"
        ascent > height -> "ascent $ascent greater than height $height"
        char.isEmpty() -> "no character"
        // A string of N characters would define N glyphs, ordinary letters of the font among them.
        char.codePointCount(0, char.length) != 1 -> "a single character expected"
        else -> null
    }

    private val ESCAPED_CHAR = Regex("""\\u([0-9A-Fa-f]{4,6})""")

    /** A backslash-u hex escape (the form the web editor saves, `titleCompiler.escapeChar`) becomes its character; a raw char stays as is. */
    private fun unescape(char: String): String {
        val codepoint = ESCAPED_CHAR.matchEntire(char)?.groupValues?.get(1)?.toInt(16) ?: return char
        return if (Character.isValidCodePoint(codepoint)) String(Character.toChars(codepoint)) else char
    }

    private fun bitmap(file: String, char: String, ascent: Int, height: Int, rejected: MutableList<Rejected>): JsonObject? {
        val reason = rejectionOf(file, char, ascent, height)
        if (reason != null) {
            rejected += Rejected(file, reason)
            return null
        }
        return JsonObject().apply {
            addProperty("type", "bitmap")
            addProperty("file", file)
            addProperty("ascent", ascent)
            addProperty("height", height)
            add("chars", JsonArray().apply { add(char) })
        }
    }
}
