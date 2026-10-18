package btcrenaud.gui.services

import btcrenaud.gui.api.Viewport
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Without the engine's resolvers MiniMessage leaves `<shift:N>` as literal text: the plain
 * rendering therefore shows exactly which shift the compiler emitted.
 */
class TitleCompilerTest {

    /** Plain text of the tree; Adventure's plain serializer needs a Paper provider at load time. */
    private fun plain(component: Component): String =
        ((component as? TextComponent)?.content() ?: "") + component.children().joinToString("") { plain(it) }

    @Test
    fun `parses the raw title as MiniMessage`() {
        val title = TitleCompiler.compileRaw("<red>Shop")
        assertEquals("Shop", plain(title))
        assertEquals(NamedTextColor.RED, title.children().firstOrNull()?.color() ?: title.color())
    }

    @Test
    fun `leaves the title untouched at the origin and on a vertical scroll`() {
        assertEquals("<shift:4>A", plain(TitleCompiler.compileRaw("<shift:4>A", Viewport())))
        // Vertical scroll cannot be expressed in the title string (it needs other ascents).
        assertEquals("<shift:4>A", plain(TitleCompiler.compileRaw("<shift:4>A", Viewport(y = 2))))
    }

    @Test
    fun `hands the template, viewport prefix included, to the parser in one pass`() {
        val seen = mutableListOf<String>()
        val parsed = TitleCompiler.compileRaw("<red><font:gui:ascent_5>X", Viewport(x = 1)) {
            seen += it
            Component.text("ok")
        }
        assertEquals(listOf("<shift:-18><red><font:gui:ascent_5>X"), seen)
        assertEquals("ok", plain(parsed))
    }

    @Test
    fun `falls back to the raw text when the parser throws`() {
        val parsed = TitleCompiler.compileRaw("<broken") { error("parse") }
        assertEquals("<broken", plain(parsed))
    }

    @Test
    fun `prefixes a single shift of one slot per scrolled column`() {
        // Shifts are relative cursor moves: prefixing once keeps every relative position.
        assertEquals(
            "<shift:-36><shift:4>A<shift:10>B",
            plain(TitleCompiler.compileRaw("<shift:4>A<shift:10>B", Viewport(x = 2))),
        )
    }

    @Test
    fun `a resend needs a followed title that really changed, compared on full components`() {
        val plainText = Component.text("A")
        val otherFont = Component.text("A").font(net.kyori.adventure.key.Key.key("gui", "ascent_5"))
        assertTrue(TitleCompiler.differs(null, plainText))
        assertFalse(TitleCompiler.differs(plainText, Component.text("A")))
        // Same legacy text, different font: still a change.
        assertTrue(TitleCompiler.differs(plainText, otherFont))
        assertTrue(TitleCompiler.needsResend(followsTitle = true, last = plainText, current = otherFont))
        assertFalse(TitleCompiler.needsResend(followsTitle = false, last = plainText, current = otherFont))
        assertFalse(TitleCompiler.needsResend(followsTitle = true, last = plainText, current = Component.text("A")))
    }
}
