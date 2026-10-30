package btcrenaud.gui.demo

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.GuiFontSet
import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.GuiPackAssembler
import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import btcrenaud.gui.resourcepack.adapters.StandaloneRPProvider
import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The demo as a server without a pack plugin ships it: the theme textures `/tw omnigui demo` writes
 * (`ensureDefaultAssets`), the published page, and the pack [GuiPackAssembler] builds from them. Every
 * glyph a demo title prints must be defined there, with its texture, height and ascent; and the editor
 * ([StandaloneRPProvider]) must offer the same character and texture id, so re-saving a menu keeps its title.
 */
class DemoPackInGameTest {

    private val dir = createTempDirectory("omnigui-demo-pack")
    private val assetsDir = dir.resolve("assets")
    private val entries = DemoPackResources.load()

    /** The menus; the page written to disk keeps every entry, as the published page does. */
    private val menus = entries.filter { it.get("type")?.asString == "open_gui" }

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun pack(): Pair<GuiPackContent, List<String>> {
        StandalonePackGenerator.ensureDefaultAssets(assetsDir)
        val pages = Files.createDirectories(dir.resolve("pages"))
        val page = JsonObject().apply { add("entries", JsonArray().apply { entries.forEach(::add) }) }
        Files.writeString(pages.resolve("${DemoPackNames.PAGE_ID}.json"), page.toString())
        val warnings = mutableListOf<String>()
        val content = GuiPackAssembler.assemble(
            assetsDir, pages, StandalonePackGenerator.standaloneRegistry(assetsDir),
            alphabetOf = { if (it == VanillaAlphabet.KEY) VanillaAlphabet.alphabet else null },
            warn = { warnings += it },
        )
        return content to warnings
    }

    private fun json(content: GuiPackContent, path: String) =
        JsonParser.parseString(String(content.files[path] ?: error("$path is not in the pack"))).asJsonObject

    /** Where the pack serves a provider's `file` (namespace `minecraft` when none). */
    private fun texturePath(file: String): String {
        val namespace = file.substringBefore(':', "minecraft")
        return "assets/$namespace/textures/${file.substringAfter(':')}"
    }

    @Test
    fun `every glyph of a demo title is in the pack with its texture, height and ascent`() {
        val (content, warnings) = pack()
        assertEquals(emptyList(), warnings, "nothing of the demo is dropped from the pack")

        val missing = mutableListOf<String>()
        var glyphs = 0
        for (menu in menus) {
            for (provider in GuiFontSet.compiledOf(menu)) {
                glyphs++
                val fontPath = GuiFonts.zipPath(GuiFonts.ascent(provider.ascent))
                val defined = json(content, fontPath).getAsJsonArray("providers").map { it.asJsonObject }.any {
                    it.get("file").asString == provider.file && it.get("height").asInt == provider.height &&
                        it.get("ascent").asInt == provider.ascent && it.getAsJsonArray("chars").map { c -> c.asString } == listOf(provider.char)
                }
                if (!defined) missing += "${menu.get("id").asString}: U+%X not in $fontPath".format(provider.char.codePointAt(0))
                val png = content.files[texturePath(provider.file)]
                if (png == null) {
                    missing += "${menu.get("id").asString}: ${provider.file} has no texture"
                    continue
                }
                val image = ImageIO.read(ByteArrayInputStream(png))
                if (image.height != provider.height) missing += "${menu.get("id").asString}: ${provider.file} is ${image.height} px high, glyph says ${provider.height}"
            }
        }
        assertTrue(glyphs > 0)
        assertEquals(emptyList(), missing)
    }

    @Test
    fun `every title line and every viewport of the demo has its font in the pack`() {
        val (content, _) = pack()
        val missing = mutableListOf<String>()
        for (menu in menus) {
            for (line in GuiFontSet.linesOf(menu)) {
                val path = GuiFonts.zipPath(GuiFonts.line(line.alphabet, line.ascent))
                if (path !in content.files) missing += "${menu.get("id").asString}: $path"
            }
            menu.getAsJsonArray("_compiled_viewports")?.forEach {
                val key = it.asJsonObject.get("key").asString
                if (key !in content.frames) missing += "${menu.get("id").asString}: viewport $key has no frames"
            }
        }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun `the editor offers each demo texture with the character, texture id and size of the demo titles`() {
        StandalonePackGenerator.ensureDefaultAssets(assetsDir)
        val provider = StandaloneRPProvider(assetsDir)
        val assets = provider.getAssets().associateBy { it.id }
        val glyphs = provider.getGlyphs().associateBy { it.id }
        val wrong = mutableListOf<String>()
        for (menu in menus) {
            for (compiled in menu.getAsJsonArray("_compiled_font_providers").map { it.asJsonObject }) {
                val assetId = compiled.get("assetId").asString
                if (assetId.startsWith("ninepatch:")) continue
                val asset = assets[assetId]
                val glyph = glyphs[assetId]
                if (asset == null || glyph == null) {
                    wrong += "${menu.get("id").asString}: $assetId unknown to the editor"
                    continue
                }
                if (asset.unicode.lowercase() != compiled.get("char").asString.lowercase()) wrong += "$assetId: editor ${asset.unicode}, demo ${compiled.get("char").asString}"
                if (asset.path != compiled.get("file").asString) wrong += "$assetId: editor file ${asset.path}, demo ${compiled.get("file").asString}"
                if (glyph.height != compiled.get("height").asInt) wrong += "$assetId: editor height ${glyph.height}, demo ${compiled.get("height").asInt}"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `a standalone codepoint follows the texture id, not its rank in the folder`() {
        StandalonePackGenerator.ensureDefaultAssets(assetsDir)
        val before = StandaloneRPProvider(assetsDir).getAssets().associate { it.id to it.unicode }
        // A file that sorts first used to shift every character after it.
        Files.copy(assetsDir.resolve("generated/button_default.png"), assetsDir.resolve("generated/aaa_admin.png"))

        val after = StandaloneRPProvider(assetsDir).getAssets().associate { it.id to it.unicode }

        assertEquals(before, after - "standalone:aaa_admin")
    }
}
