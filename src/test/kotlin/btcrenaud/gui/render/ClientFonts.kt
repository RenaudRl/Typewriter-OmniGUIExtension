package btcrenaud.gui.render

import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.kyori.adventure.key.Key
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile
import javax.imageio.ImageIO

/** A glyph as the 26.3 client resolves it in a font: its cursor advance and, for a bitmap, where it is drawn from. */
sealed interface ClientGlyph {
    val advance: Int
}

/** A `space` provider character: moves the cursor, draws nothing. */
data class SpaceGlyph(override val advance: Int) : ClientGlyph

/** A `bitmap` provider cell. [image] is null when the sheet is unknown here (vanilla sheet without a client jar). */
data class BitmapCell(
    override val advance: Int,
    val image: BufferedImage?,
    val cellX: Int,
    val cellY: Int,
    val cellWidth: Int,
    val cellHeight: Int,
    val height: Int,
    val ascent: Int,
) : ClientGlyph

/** No provider of the font has the character: the client draws its white box and advances by 6 (`SpecialGlyphs.MISSING`). */
data object MissingGlyph : ClientGlyph {
    override val advance = 6
}

/**
 * The vanilla font sheets (`minecraft:font/ascii.png` and its siblings) a pack points to without shipping them.
 *
 * With the client jar ([clientJar], local only, never copied into the repository) a cell is read and
 * measured like any texture. Without it, the advance comes from the table measured on the 26.3 sheets
 * ([VanillaAlphabet]); that table is a FONT table (first provider wins, the `space` provider first), so the
 * characters of the vanilla `space` provider are given back their sheet value: an empty cell, which the
 * client advances by 1 (0 opaque column + 1 px of spacing). [DemoTitleRenderTool] checks this rule
 * against the jar when one is given.
 */
class VanillaSheets(private val clientJar: ZipFile? = null) {

    private val sheets = HashMap<String, BufferedImage?>()

    fun image(file: String): BufferedImage? {
        val jar = clientJar ?: return null
        return sheets.getOrPut(file) {
            jar.getEntry(texturePath(file))?.let { entry -> jar.getInputStream(entry).use(ImageIO::read) }
        }
    }

    fun advance(codepoint: Int): Int? =
        if (codepoint in VANILLA_SPACES) EMPTY_CELL_ADVANCE else VanillaAlphabet.alphabet.advances[codepoint]

    companion object {
        /** Characters of the vanilla `space` provider (`minecraft:include/space`). */
        val VANILLA_SPACES: Set<Int> = setOf(0x20, 0x200C)
        private const val EMPTY_CELL_ADVANCE = 1
    }
}

/** Where the client reads the texture `ns:path` of a provider (namespace `minecraft` when none). */
fun texturePath(file: String): String {
    val namespace = if (':' in file) file.substringBefore(':') else "minecraft"
    return "assets/$namespace/textures/${file.substringAfter(':')}"
}

/**
 * The fonts of a resource pack, resolved with the client's rules (`FontSet`, `BitmapProvider`, `SpaceProvider`):
 * the FIRST provider of a font that defines a character gives its glyph; a bitmap advances by its last opaque
 * column scaled to `height / cell height`, rounded, + 1; a space by its declared advance.
 *
 * [packFile] reads a file of the pack by its zip path. The font `minecraft:default` is the vanilla one (its
 * `space` provider first, then the three sheets), as the client builds it whatever the server pack.
 */
class ClientFonts(private val packFile: (String) -> ByteArray?, private val vanilla: VanillaSheets) {

    private val fonts = HashMap<Key, List<JsonObject>>()
    private val glyphs = HashMap<Pair<Key, Int>, ClientGlyph>()
    private val images = HashMap<String, BufferedImage?>()

    fun glyph(font: Key, codepoint: Int): ClientGlyph = glyphs.getOrPut(font to codepoint) {
        providers(font).firstNotNullOfOrNull { glyphOf(it, codepoint) } ?: MissingGlyph
    }

    fun providers(font: Key): List<JsonObject> = fonts.getOrPut(font) {
        if (font == VanillaAlphabet.KEY) return@getOrPut vanillaDefault()
        val bytes = packFile("assets/${font.namespace()}/font/${font.value()}.json") ?: return@getOrPut emptyList()
        JsonParser.parseString(String(bytes, Charsets.UTF_8)).asJsonObject.getAsJsonArray("providers")
            .flatMap { element -> resolveReference(element as JsonObject) }
    }

    private fun resolveReference(provider: JsonObject): List<JsonObject> =
        if (provider.get("type")?.asString == "reference") providers(Key.key(provider.get("id").asString)) else listOf(provider)

    private fun vanillaDefault(): List<JsonObject> {
        val all = VanillaAlphabet.alphabet.providers.map { it.asJsonObject }
        return all.filter { it.get("type").asString == "space" } + all.filter { it.get("type").asString != "space" }
    }

    private fun glyphOf(provider: JsonObject, codepoint: Int): ClientGlyph? = when (provider.get("type")?.asString) {
        "space" -> provider.getAsJsonObject("advances").entrySet()
            .firstOrNull { (char, _) -> char.codePointAt(0) == codepoint }
            ?.let { (_, advance) -> SpaceGlyph(advance.asDouble.toInt()) }
        "bitmap" -> bitmapGlyph(provider, codepoint)
        else -> null // ttf / unihex: not used by the GUI packs
    }

    private fun bitmapGlyph(provider: JsonObject, codepoint: Int): ClientGlyph? {
        val rows = (provider.get("chars") as JsonArray).map { it.asString.codePoints().toArray() }
        val row = rows.indexOfFirst { codepoint in it }.takeIf { it >= 0 } ?: return null
        val column = rows[row].indexOf(codepoint)
        if (codepoint == 0) return null
        val file = provider.get("file").asString
        val height = provider.get("height")?.asInt ?: DEFAULT_HEIGHT
        val ascent = provider.get("ascent").asInt
        val image = textureImage(file)
        if (image == null) {
            val advance = vanilla.advance(codepoint) ?: return MissingGlyph
            return BitmapCell(advance, null, 0, 0, 0, 0, height, ascent)
        }
        val columns = rows.first().size
        val cellWidth = image.width / columns
        val cellHeight = image.height / rows.size
        val advance = BitmapGlyphWidth.metrics(image, rows.size, columns, height, row, column).advance
        return BitmapCell(advance, image, column * cellWidth, row * cellHeight, cellWidth, cellHeight, height, ascent)
    }

    private fun textureImage(file: String): BufferedImage? = images.getOrPut(file) {
        packFile(texturePath(file))?.let { ImageIO.read(ByteArrayInputStream(it)) } ?: vanilla.image(file)
    }

    private companion object {
        const val DEFAULT_HEIGHT = 8
    }
}
