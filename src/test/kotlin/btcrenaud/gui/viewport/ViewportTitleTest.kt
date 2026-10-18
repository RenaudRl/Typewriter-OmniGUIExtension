package btcrenaud.gui.viewport

import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.MagicDigitFontGenerator
import btcrenaud.gui.resourcepack.font.GuiTagResolvers
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import kotlin.test.Test
import kotlin.test.assertEquals

class ViewportTitleTest {

    private val frames = FrameSet("0a1b2c3d", "map", columns = 3, rows = 2, advances = listOf(5, 4, 2, 6, 6, 6))
    private val missing = mutableListOf<String>()
    private val resolver = ViewportTitle.resolver({ if (it == frames.key) frames else null }, missing::add)

    private fun parse(title: String): Component =
        MiniMessage.miniMessage().deserialize(title, TagResolver.resolver(GuiTagResolvers.shift(), resolver))

    /** The characters of the viewport font in [component], in order, as frame indexes. */
    private fun frameChars(component: Component): List<Int> = buildList {
        fun walk(node: Component) {
            if (node.font() == GuiFonts.viewport(frames.key) && node is TextComponent) {
                add(node.content().codePointAt(0) - FrameSet.FIRST_CODEPOINT)
            }
            node.children().forEach(::walk)
        }
        walk(component)
    }

    @Test
    fun `published tag without a position shows frame 0`() {
        assertEquals(listOf(0), frameChars(parse("<shift:10><gui_viewport:0a1b2c3d>")))
    }

    @Test
    fun `a rewritten position picks the frame of its column and row, bounded`() {
        val title = ViewportTitle.withPositions("<gui_viewport:0a1b2c3d>a<gui_viewport:ffffffff>") { key ->
            if (key == "0a1b2c3d") ViewportPosition(column = 1, row = 1) else null
        }
        assertEquals("<gui_viewport:0a1b2c3d:1:1>a<gui_viewport:ffffffff>", title)
        assertEquals(listOf(4), frameChars(parse(title)))
        assertEquals(listOf(5), frameChars(parse("<gui_viewport:0a1b2c3d:9:9>")))
    }

    @Test
    fun `unknown key inserts nothing and is reported`() {
        assertEquals(emptyList(), frameChars(parse("<gui_viewport:ffffffff>")))
        // MiniMessage may resolve a tag more than once: compare as a set.
        assertEquals(setOf("ffffffff"), missing.toSet())
    }

    @Test
    fun `scrolling is bounded to the generated positions, the largest viewport of the name wins`() {
        val small = frames.copy(key = "ffffffff", columns = 2, rows = 1)
        val start = ViewportPosition()
        assertEquals(ViewportPosition(2, 0), start.moved(5, -3, listOf(frames, small)))
        assertEquals(ViewportPosition(1, 1), ViewportPosition(2, 0).moved(-1, 1, listOf(frames)))
        assertEquals(ViewportPosition(0, 0), start.moved(1, 1, emptyList()))
    }

    @Test
    fun `an extreme delta does not overflow, it stops at the edge`() {
        val position = ViewportPosition(column = 2, row = 1)
        assertEquals(ViewportPosition(2, 1), position.moved(Int.MAX_VALUE, Int.MAX_VALUE, listOf(frames)))
        assertEquals(ViewportPosition(0, 0), position.moved(Int.MIN_VALUE, Int.MIN_VALUE, listOf(frames)))
    }

    @Test
    fun `keysIn only sees published tags`() {
        assertEquals(setOf("0a1b2c3d"), ViewportTitle.keysIn("<gui_viewport:0a1b2c3d><gui_viewport:nope><gui_viewport:0a1b2c3d>"))
    }

    @Test
    fun `net zero - the frame brings the cursor back where it took it`() {
        val inserted = frames.component(2, 0)
        assertEquals(
            listOf(
                Component.text(FrameSet.char(2)).font(GuiFonts.viewport(frames.key)).color(NamedTextColor.WHITE),
                MagicDigitFontGenerator.spaceComponent(-2),
            ),
            inserted.children(),
        )
    }
}
