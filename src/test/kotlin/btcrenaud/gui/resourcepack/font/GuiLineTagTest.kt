package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.MagicDigitFontGenerator
import com.google.gson.JsonArray
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `<gui_line>`: measuring a text, then aligning it in its width with the cursor brought back.
 * Test alphabet: `A` 6 px, `i` 2 px, space 4 px; any other character is missing (6 px).
 */
class GuiLineTagTest {

    private val alphabetKey = Key.key("test", "alpha")
    private val alphabet = TextAlphabet(
        alphabetKey,
        JsonArray(),
        mapOf('A'.code to 6, 'i'.code to 2, ' '.code to 4),
    )
    private val lineFont = GuiFonts.line(alphabetKey, 5)

    private val mini = MiniMessage.miniMessage()

    private fun render(text: String, available: TextAlphabet? = alphabet): Component =
        mini.deserialize(text, GuiTagResolvers.shift(), GuiTagResolvers.line({ available }, registry = null), image)

    /** `<img>`: a private-use character in a foreign font, like a pack image. */
    private val image = TagResolver.resolver("img") { _, _ ->
        Tag.selfClosingInserting(Component.text(String(Character.toChars(0xE900))).font(Key.key("emoji", "font")))
    }

    private fun measure(component: Component, glyph: (Int) -> Int? = { null }) =
        GuiLineMeasure.advance(component, alphabet, glyph)

    private fun segments(component: Component, inherited: Key? = null): List<Pair<String, Key?>> {
        val font = component.font() ?: inherited
        val text = (component as? TextComponent)?.content().orEmpty()
        return (if (text.isEmpty()) emptyList() else listOf(text to font)) +
            component.children().flatMap { segments(it, font) }
    }

    private fun plain(component: Component) = segments(component).joinToString("") { it.first }

    // ─── measure ──────────────────────────────────────────────────────────────

    @Test
    fun `the advance is the sum of the alphabet advances`() {
        assertEquals(6 + 2 + 4 + 6, measure(render("Ai A")))
    }

    @Test
    fun `bold adds one pixel to every character that is not a space`() {
        assertEquals(7 + 3 + 4 + 7, measure(render("<bold>Ai A</bold>")))
    }

    @Test
    fun `a character missing from the alphabet advances like the missing glyph`() {
        assertEquals(6, measure(render("Z")))
    }

    @Test
    fun `a shift moves the cursor forward or back by the requested pixels`() {
        assertEquals(6 + 10 + 2, measure(render("A<shift:10>i")))
        assertEquals(6 - 3 + 2, measure(render("A<shift:-3>i")))
    }

    @Test
    fun `bold does not apply to spacings`() {
        assertEquals(7 + 10, measure(render("<bold>A<shift:10></bold>")))
    }

    @Test
    fun `bold applies neither to negative spacings nor to multi-character spacings`() {
        // 300 px = several gui:space characters; each would carry a spare bold pixel.
        assertEquals(7 + 300 - 3, measure(render("<bold>A<shift:300><shift:-3></bold>")))
    }

    @Test
    fun `a translatable or a selector is measured by its text`() {
        assertEquals(6 + 2, measure(Component.translatable("Ai")))
        assertEquals(6, measure(Component.selector("A")))
        assertEquals(6 + 2 + 6, measure(Component.text("A").append(Component.translatable("i")).append(Component.text("A"))))
    }

    @Test
    fun `a pack image advances by its known width, otherwise by the missing glyph`() {
        assertEquals(6 + 11, measure(render("A<img>"), glyph = { if (it == 0xE900) 11 else null }))
        assertEquals(6 + 6, measure(render("A<img>")))
    }

    // ─── tag ──────────────────────────────────────────────────────────────────

    private fun space(pixels: Int) = MagicDigitFontGenerator.spaceChar(pixels)

    @Test
    fun `left, the text starts at the origin and the cursor returns to it`() {
        val result = render("<gui_line:5:left:50:test:alpha>Ai A</gui_line>")
        assertEquals(listOf("Ai A" to lineFont, space(-18) to GuiFonts.SPACE), segments(result))
    }

    @Test
    fun `center, the lead is half of the free space`() {
        val result = render("<gui_line:5:center:50:test:alpha>Ai A</gui_line>")
        assertEquals(
            listOf(space(16) to GuiFonts.SPACE, "Ai A" to lineFont, space(-34) to GuiFonts.SPACE),
            segments(result),
        )
    }

    @Test
    fun `right, the lead is all of the free space`() {
        val result = render("<gui_line:5:right:50:test:alpha>Ai A</gui_line>")
        assertEquals(
            listOf(space(32) to GuiFonts.SPACE, "Ai A" to lineFont, space(-50) to GuiFonts.SPACE),
            segments(result),
        )
    }

    @Test
    fun `the cursor always returns to its starting point`() {
        for (align in listOf("left", "center", "right")) {
            val result = render("<gui_line:5:$align:50:test:alpha>A<bold>ii</bold><shift:7>A</gui_line>")
            assertEquals(0, measure(result), align)
        }
    }

    @Test
    fun `a negative ascent names its font with a dash`() {
        val result = render("<gui_line:-12:left:10:test:alpha>A</gui_line>")
        assertEquals(Key.key("gui", "line/test/alpha/a-12"), segments(result).first().second)
    }

    @Test
    fun `an image in the content keeps its own font`() {
        val result = render("<gui_line:5:left:50:test:alpha>A<img></gui_line>")
        val content = segments(result).filter { it.second != GuiFonts.SPACE }
        assertEquals(Key.key("emoji", "font"), content.last().second)
        assertEquals(lineFont, content.first().second)
    }

    @Test
    fun `an unavailable alphabet leaves the content on the title line`() {
        val result = render("<gui_line:5:center:50:test:alpha>Ai A</gui_line>", available = null)
        assertEquals("Ai A", plain(result))
        assertTrue(segments(result).all { it.second == null }, "no font set")
    }

    @Test
    fun `unreadable arguments leave the tag as is`() {
        val result = render("<gui_line:top:center:50:test:alpha>Ai A</gui_line>")
        assertTrue("Ai A" in plain(result))
        assertFalse(segments(result).any { it.second == lineFont })
    }
}
