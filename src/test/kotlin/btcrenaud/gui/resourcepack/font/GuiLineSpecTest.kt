package btcrenaud.gui.resourcepack.font

import com.google.gson.JsonParser
import net.kyori.adventure.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Arguments of `<gui_line:T:ALIGN:W:ALPHABET>`: the alphabet key itself contains a `:`. */
class GuiLineSpecTest {

    private fun parse(vararg arguments: String) = GuiLineSpec.parse(arguments.toList())

    @Test
    fun `the alphabet keeps its colon`() {
        // MiniMessage cuts `uicore:btc/d0` into two arguments; they are glued back together.
        val spec = parse("5", "center", "120", "uicore", "btc/d0")
        assertEquals(GuiLineSpec(5, LineAlign.CENTER, 120, Key.key("uicore", "btc/d0")), spec)
    }

    @Test
    fun `a negative ascent and an uppercase alignment are read`() {
        val spec = parse("-12", "RIGHT", "0", "uicore:text/d0")
        assertEquals(GuiLineSpec(-12, LineAlign.RIGHT, 0, Key.key("uicore", "text/d0")), spec)
    }

    @Test
    fun `the vanilla alphabet key is a valid argument`() {
        assertEquals(Key.key("minecraft", "default"), parse("7", "left", "90", "minecraft", "default")?.alphabet)
    }

    @Test
    fun `unreadable arguments give no reading`() {
        assertNull(parse("5", "center", "120"), "alphabet missing")
        assertNull(parse("top", "center", "120", "uicore:btc/d0"), "ascent not an integer")
        assertNull(parse("5", "middle", "120", "uicore:btc/d0"), "unknown alignment")
        assertNull(parse("5", "left", "-3", "uicore:btc/d0"), "negative width")
        assertNull(parse("5", "left", "10", "UICORE:Btc"), "invalid font key")
    }

    @Test
    fun `scan reads every opening tag of a title and flags the unreadable one`() {
        val title = "<gui_line:7:left:90:uicore:btc/d0><red>Name</gui_line>" +
            "<shift:4><gui_line:x:left:90:uicore:btc/d0>other</gui_line>" +
            "<gui_line:-3:right:40:uicore:text/d0>1</gui_line>"
        val scanned = GuiLineSpec.scan(title)
        assertEquals(3, scanned.size)
        assertEquals(
            listOf(7 to "uicore:btc/d0", -3 to "uicore:text/d0"),
            GuiLineSpec.findIn(title).map { it.ascent to it.alphabet.asString() },
        )
        assertNull(scanned[1].second)
        assertEquals("<gui_line:x:left:90:uicore:btc/d0>", scanned[1].first)
    }

    @Test
    fun `lead aligns the text left, center or right and is never negative`() {
        fun lead(align: LineAlign, textWidth: Int) = GuiLineSpec(0, align, 100, Key.key("a:b")).lead(textWidth)
        assertEquals(0, lead(LineAlign.LEFT, 30))
        assertEquals(35, lead(LineAlign.CENTER, 30))
        assertEquals(70, lead(LineAlign.RIGHT, 30))
        assertEquals(0, lead(LineAlign.CENTER, 140), "a text too wide overflows to the right")
        assertEquals(0, lead(LineAlign.RIGHT, 140))
    }

    @Test
    fun `titles reads the entry and view titles with their path`() {
        val entry = JsonParser.parseString(
            """{"title":"A","views":[{"id":"v1","title":"B"},{"id":"v2","name":"not a title"}],
               "layoutPool":[{"value":{"title":{"x":1}}}]}""",
        )
        assertEquals(listOf("title" to "A", "views[0].title" to "B"), GuiLineSpec.titles(entry))
    }
}
