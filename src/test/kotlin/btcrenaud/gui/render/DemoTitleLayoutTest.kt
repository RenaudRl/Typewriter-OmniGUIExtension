package btcrenaud.gui.render

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bench bots cannot see a title: this test looks at it instead. Every demo title is laid out by the
 * client's rules ([ClientTitleRenderer]) over the pack the server builds, and every layer must land on the
 * pixel its author chose in the editor.
 */
class DemoTitleLayoutTest {

    private val dir = createTempDirectory("omnigui-demo-titles")

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun problems(content: GuiPackContent, files: (String) -> ByteArray? = content.files::get): Pair<Int, List<String>> {
        val renderer = ClientTitleRenderer(ClientFonts(files, VanillaSheets()))
        val scopes = DemoTitles.menus.flatMap(DemoTitles::scopes)
        val problems = scopes.flatMap { scope -> DemoTitles.mismatches(scope, renderer.layout(DemoTitles.resolve(scope.title, content))) }
        return scopes.sumOf { it.layers.size } to problems
    }

    @Test
    fun `every layer of every demo title lands where its author put it`() {
        val (layers, problems) = problems(DemoTitles.assemble(dir))

        assertTrue(layers > 100, "the demo titles draw layers: $layers")
        assertEquals(emptyList(), problems)
    }

    @Test
    fun `a space in a line font advances by 4 px, as in the vanilla font`() {
        val content = DemoTitles.assemble(dir)
        val fonts = ClientFonts(content.files::get, VanillaSheets())
        val lines = content.files.keys.filter { it.startsWith("assets/gui/font/line/") }

        assertTrue(lines.isNotEmpty())
        for (path in lines) {
            val font = net.kyori.adventure.key.Key.key(GuiFonts.NAMESPACE, path.removePrefix("assets/gui/font/").removeSuffix(".json"))
            assertEquals(SpaceGlyph(4), fonts.glyph(font, ' '.code), path)
            assertEquals(VanillaAlphabet.alphabet.advances[' '.code], fonts.glyph(font, ' '.code).advance)
        }
    }

    @Test
    fun `a line font whose sheet answers the space before the space provider is caught`() {
        val content = DemoTitles.assemble(dir)
        // The pack shipped until 0.20: the space provider after the ascii sheet, whose empty cell advances by 1.
        val spaceLast = content.files.mapValues { (path, bytes) ->
            if (!path.startsWith("assets/gui/font/line/")) return@mapValues bytes
            val providers = JsonParser.parseString(String(bytes)).asJsonObject.getAsJsonArray("providers").map { it.asJsonObject }
            val reordered = providers.filter { it.get("type").asString != "space" } + providers.filter { it.get("type").asString == "space" }
            JsonObject().apply { add("providers", com.google.gson.JsonArray().apply { reordered.forEach(::add) }) }.toString().toByteArray()
        }

        val (_, problems) = problems(content, spaceLast::get)

        // "Theme: buttons and small pieces" holds 4 spaces: the button under it moves 12 px left, as seen in game.
        assertTrue(problems.any { it.startsWith("omnigui_demo_theme-buttons: image button_default at x=-12, author x=0") }, problems.joinToString("\n"))
    }
}
