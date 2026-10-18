package btcrenaud.gui.editor.assets

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.kyori.adventure.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fonts of the GUI pack: never `minecraft:default`, and never a provider the client would
 * reject, since it would drop the whole font that holds it.
 */
class GuiFontSetTest {

    private val glyphE900 = String(Character.toChars(0xE900))

    private fun compiled(file: String, ascent: Int = 7, height: Int = 18, char: String = "") =
        GuiFontSet.CompiledProvider(file, char, ascent, height)

    @Test
    fun `every font is in the gui namespace`() {
        val result = GuiFontSet.build(
            customProviders = emptyList(),
            compiled = listOf(compiled("minecraft:gui/ninepatch/abc.png", ascent = 3, char = glyphE900)),
        )
        assertTrue(result.fonts.keys.all { it.namespace() == "gui" })
        assertFalse(result.fonts.keys.any { it.asString() == "minecraft:default" })
        assertTrue(GuiFonts.SPACE in result.fonts)
    }

    @Test
    fun `the same character at two heights goes to two distinct fonts`() {
        val result = GuiFontSet.build(
            customProviders = emptyList(),
            compiled = listOf(
                compiled("emoji:font/a.png", ascent = 5, char = glyphE900),
                compiled("emoji:font/a.png", ascent = -3, char = glyphE900),
            ),
        )
        assertEquals(1, result.fonts.getValue(GuiFonts.ascent(5)).size())
        assertEquals(1, result.fonts.getValue(GuiFonts.ascent(-3)).size())
        assertEquals("gui:ascent_neg3", GuiFonts.ascent(-3).asString())
    }

    @Test
    fun `a Windows disk path is rejected, never written`() {
        val result = GuiFontSet.build(
            customProviders = emptyList(),
            compiled = listOf(compiled("plugins\\Typewriter\\gui\\assets\\custom\\a.png", ascent = 4, char = glyphE900)),
        )
        assertEquals(1, result.rejected.size)
        assertFalse(GuiFonts.ascent(4) in result.fonts)
    }

    @Test
    fun `an ascent above the height is rejected`() {
        val result = GuiFontSet.build(
            customProviders = emptyList(),
            compiled = listOf(compiled("minecraft:gui/a.png", ascent = 20, height = 18, char = glyphE900)),
        )
        assertEquals("ascent 20 greater than height 18", result.rejected.single().reason)
    }

    @Test
    fun `compiled duplicates are written once`() {
        val result = GuiFontSet.build(
            customProviders = emptyList(),
            compiled = List(3) { compiled("minecraft:gui/a.png", ascent = 2, char = glyphE900) },
        )
        assertEquals(1, result.fonts.getValue(GuiFonts.ascent(2)).size())
    }

    /**
     * The web editor saves `char` in its escaped form (a backslash-u and hex digits, six characters).
     * Written as is, the font defined `\`, `u`, `E`... and never the glyph: an empty square in game.
     */
    @Test
    fun `a char escaped by the editor is decoded to the real character`() {
        val entry = JsonObject().apply {
            add("_compiled_font_providers", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("file", "minecraft:gui/custom/a.png")
                    addProperty("char", "\\u" + "E900")
                    addProperty("ascent", -5)
                    addProperty("height", 128)
                })
                add(JsonObject().apply {
                    addProperty("file", "minecraft:gui/custom/b.png")
                    addProperty("char", "\\u" + "F0001")
                })
            })
        }
        val chars = GuiFontSet.compiledOf(entry).map { it.char }
        assertEquals(listOf(glyphE900, String(Character.toChars(0xF0001))), chars)
    }

    @Test
    fun `a raw char is kept as is`() {
        val entry = JsonObject().apply {
            add("_compiled_font_providers", JsonArray().apply {
                add(JsonObject().apply { addProperty("file", "minecraft:gui/a.png"); addProperty("char", glyphE900) })
            })
        }
        assertEquals(glyphE900, GuiFontSet.compiledOf(entry).single().char)
    }

    @Test
    fun `a multi-character char is rejected`() {
        val result = GuiFontSet.build(emptyList(), listOf(compiled("minecraft:gui/a.png", char = "ab")))
        assertEquals("a single character expected", result.rejected.single().reason)
    }

    @Test
    fun `hand-made providers join the glyphs font`() {
        val custom = JsonObject().apply { addProperty("type", "space") }
        val result = GuiFontSet.build(listOf(custom), emptyList())
        assertEquals(custom, result.fonts.getValue(GuiFonts.GLYPHS)[0])
    }

    // ─── line fonts ───────────────────────────────────────────────────────────

    private val alphabet = Key.key("uicore", "text/d0")

    private fun providers(json: String): JsonArray = JsonParser.parseString(json).asJsonArray

    /** Like a text alphabet: a space provider, `A` at ascent 14 (height 17), then taller cells. */
    private val base = providers(
        """[
          {"type":"space","advances":{" ":4}},
          {"type":"bitmap","file":"uicore:font/text/p0.png","ascent":14,"height":17,"chars":["abc"]},
          {"type":"bitmap","file":"uicore:font/text/p1.png","ascent":14,"height":17,"chars":["ABC"]},
          {"type":"bitmap","file":"uicore:font/text/p2.png","ascent":17,"height":21,"chars":["xyz"]}
        ]""",
    )

    private fun ascents(providers: JsonArray) =
        providers.map { it.asJsonObject }.filter { it.get("type").asString == "bitmap" }.map { it.get("ascent").asInt }

    @Test
    fun `each bitmap is shifted by the gap between the wanted ascent and that of A`() {
        // A is in p1 (ascent 14); aiming at 7 shifts everything by -7, p2 included (17 -> 10).
        val derived = GuiFontSet.deriveLine(base, 7)
        assertEquals(listOf(7, 7, 10), ascents(derived.providers))
        assertTrue(derived.rejected.isEmpty())
    }

    @Test
    fun `aiming at the ascent of A leaves the font unchanged`() {
        assertEquals(base, GuiFontSet.deriveLine(base, 14).providers)
    }

    @Test
    fun `non-bitmap providers are copied as is, in order`() {
        val derived = GuiFontSet.deriveLine(base, -12)
        assertEquals(base[0], derived.providers[0])
        assertEquals(listOf(-12, -12, -9), ascents(derived.providers))
    }

    @Test
    fun `a bitmap whose ascent would exceed its height is dropped and reported`() {
        val derived = GuiFontSet.deriveLine(base, 20)
        assertEquals(emptyList(), ascents(derived.providers))
        assertEquals(
            listOf("uicore:font/text/p0.png", "uicore:font/text/p1.png", "uicore:font/text/p2.png"),
            derived.rejected.map { it.file },
        )
        assertEquals("ascent 20 greater than height 17", derived.rejected.first().reason)
    }

    @Test
    fun `only the bitmap that is too high is dropped, the others stay`() {
        val derived = GuiFontSet.deriveLine(base, 18)
        assertEquals(listOf(21), ascents(derived.providers))
        assertEquals(2, derived.rejected.size)
    }

    @Test
    fun `without an A, the reference is the first bitmap`() {
        val noCapital = providers(
            """[{"type":"bitmap","file":"a:p.png","ascent":10,"height":12,"chars":["bc"]},
                {"type":"bitmap","file":"a:q.png","ascent":12,"height":12,"chars":["de"]}]""",
        )
        assertEquals(listOf(3, 5), ascents(GuiFontSet.deriveLine(noCapital, 3).providers))
    }

    @Test
    fun `the base font is not modified`() {
        val before = base.deepCopy()
        GuiFontSet.deriveLine(base, -5)
        assertEquals(before, base)
    }

    @Test
    fun `maxLineAscent is the last ascent deriveLine accepts whole`() {
        val max = assertNotNull(GuiFontSet.maxLineAscent(base))
        assertEquals(17, max)
        assertTrue(GuiFontSet.deriveLine(base, max).rejected.isEmpty())
        assertTrue(GuiFontSet.deriveLine(base, max + 1).rejected.isNotEmpty())
    }

    @Test
    fun `maxLineAscent follows the reference without an A and a tighter bitmap`() {
        val noCapital = providers(
            """[{"type":"bitmap","file":"a:p.png","ascent":10,"height":12,"chars":["bc"]},
                {"type":"bitmap","file":"a:q.png","ascent":12,"height":12,"chars":["de"]}]""",
        )
        val max = assertNotNull(GuiFontSet.maxLineAscent(noCapital))
        assertEquals(10, max)
        assertTrue(GuiFontSet.deriveLine(noCapital, max + 1).rejected.isNotEmpty())
    }

    @Test
    fun `maxLineAscent is null without a bitmap, hence without a limit`() {
        assertNull(GuiFontSet.maxLineAscent(providers("""[{"type":"space","advances":{" ":4}}]""")))
    }

    @Test
    fun `the key of a line font carries the alphabet and the ascent`() {
        assertEquals("gui:line/uicore/text/d0/a7", GuiFonts.line(alphabet, 7).asString())
        assertEquals("gui:line/uicore/text/d0/a-12", GuiFonts.line(alphabet, -12).asString())
        assertEquals("assets/gui/font/line/uicore/text/d0/a-12.json", GuiFonts.zipPath(GuiFonts.line(alphabet, -12)))
        assertEquals("gui:line/minecraft/default/a7", GuiFonts.line(Key.key("minecraft", "default"), 7).asString())
    }

    @Test
    fun `build writes one font per alphabet and ascent pair, once`() {
        val result = GuiFontSet.build(
            customProviders = emptyList(),
            compiled = emptyList(),
            lines = listOf(
                GuiFontSet.LineFont(alphabet, 7, base),
                GuiFontSet.LineFont(alphabet, 7, base),
                GuiFontSet.LineFont(alphabet, -3, base),
            ),
        )
        assertTrue(GuiFonts.line(alphabet, 7) in result.fonts)
        assertTrue(GuiFonts.line(alphabet, -3) in result.fonts)
        assertEquals(base.size(), result.fonts.getValue(GuiFonts.line(alphabet, 7)).size())
        assertTrue(result.fonts.keys.all { it.namespace() == "gui" })
    }

    @Test
    fun `build names the font in a dropped provider and does not write an empty font`() {
        val result = GuiFontSet.build(emptyList(), emptyList(), lines = listOf(GuiFontSet.LineFont(alphabet, 40, base)))
        assertFalse(GuiFonts.line(alphabet, 40) in result.fonts)
        assertTrue("gui:line/uicore/text/d0/a40" in result.rejected.first().file)
    }

    @Test
    fun `the vanilla alphabet derives a valid line font`() {
        val vanilla = btcrenaud.gui.resourcepack.font.VanillaAlphabet.alphabet
        val derived = GuiFontSet.deriveLine(vanilla.providers, 7)
        assertTrue(derived.rejected.isEmpty())
        // A sits at ascent 7: aiming at 7 leaves the ascii bitmap unchanged.
        assertTrue(ascents(derived.providers).contains(7))
        assertNotNull(GuiFontSet.maxLineAscent(vanilla.providers))
    }

    @Test
    fun `linesOf collects the gui_line of the title and the views, once per pair`() {
        val entry = JsonParser.parseString(
            """{"title":"<gui_line:7:left:90:uicore:btc/d0>Name</gui_line><shift:4><gui_line:7:center:30:uicore:btc/d0>x</gui_line>",
               "views":[{"title":"<gui_line:-3:right:40:uicore:text/d0>1</gui_line>"}],
               "displayName":"<gui_line:9:left:10:uicore:btc/d0>not a title</gui_line>"}""",
        ).asJsonObject
        assertEquals(
            listOf(7 to "uicore:btc/d0", -3 to "uicore:text/d0"),
            GuiFontSet.linesOf(entry).map { it.ascent to it.alphabet.asString() },
        )
    }

    @Test
    fun `linesOf ignores a title without gui_line and an unreadable tag`() {
        val entry = JsonObject().apply { addProperty("title", "<red>Menu</red><gui_line:x:left:1:a:b>") }
        assertEquals(emptyList(), GuiFontSet.linesOf(entry))
    }
}
