package btcrenaud.gui.editor.assets

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.pack.PackFingerprint
import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.SheetGrid
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A glyph sheet of a pack plugin keeps its split in the fonts the assembler writes, and the pack carries its stamp. */
class GuiPackAssemblerSheetGridTest {

    private val dir: Path = createTempDirectory("omnigui-sheet-test")
    private val glyph = String(Character.toChars(0xE123))

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private class Sheets(private val grids: Map<String, SheetGrid>) : ResourcePackProvider {
        override val providerId = "sheets"
        override val displayName = "sheets"
        override val priority = 100
        override fun isAvailable() = true
        override fun getGlyphs() = emptyList<GlyphInfo>()
        override fun getSheetGrids() = grids
        override fun getGlyphTexture(glyphId: String): ByteArray? = null
        override fun getGlyphWidths() = emptyMap<Int, Int>()
        override fun getAssets() = emptyList<AssetInfo>()
    }

    private fun publishPage(file: String) {
        val entry = JsonObject().apply {
            addProperty("id", "menu_a")
            add("_compiled_font_providers", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("file", file)
                    addProperty("char", glyph)
                    addProperty("ascent", 7)
                    addProperty("height", 8)
                })
            })
        }
        val pages = dir.resolve("pages").also(Files::createDirectories)
        Files.writeString(pages.resolve("menu.json"), JsonObject().apply { add("entries", JsonArray().apply { add(entry) }) }.toString())
    }

    private fun assemble(grids: Map<String, SheetGrid>): GuiPackContent {
        val registry = ResourcePackRegistry().apply { register(Sheets(grids)) }
        return GuiPackAssembler.assemble(dir.resolve("assets"), dir.resolve("pages"), registry, alphabetOf = { null }, warn = {})
    }

    private fun rowsOf(content: GuiPackContent): List<String> {
        val font = JsonParser.parseString(String(content.files.getValue("assets/gui/font/ascent_7.json"))).asJsonObject
        return font.getAsJsonArray("providers").single().asJsonObject.getAsJsonArray("chars").map { it.asString }
    }

    @Test
    fun `a glyph of a sheet the provider describes keeps the cut of that sheet in the pack font`() {
        publishPage("grades:font/grades/rank.png")

        val rows = rowsOf(assemble(mapOf("grades:font/grades/rank.png" to SheetGrid(rows = 3, columns = 2))))

        assertEquals(3, rows.size, "the three rows of the sheet, not one cell")
        assertEquals(glyph + "\u0000", rows[0], "the glyph is cell (0, 0), the rest of the row is empty")
        assertEquals("\u0000\u0000", rows[1])
    }

    @Test
    fun `without a sheet cut the glyph stays one cell`() {
        publishPage("gui:font/glyph.png")

        assertEquals(listOf(glyph), rowsOf(assemble(emptyMap())))
    }

    @Test
    fun `the pack carries the stamp of all its other files, and it changes with them`() {
        publishPage("gui:font/glyph.png")
        val first = assemble(emptyMap())
        val stamp = String(first.files.getValue(PackFingerprint.PATH))
        assertEquals(PackFingerprint.of(first.files), stamp)

        publishPage("gui:font/other.png")

        assertTrue(stamp != String(assemble(emptyMap()).files.getValue(PackFingerprint.PATH)))
    }
}
