package btcrenaud.gui.services

import btcrenaud.gui.GuiFactory
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * What an open menu does with its title on a repaint: who is told, and what it remembers as shown.
 * A resend reopens the client window, so every case that must NOT send is as important as the ones
 * that must.
 */
class TitleResendTest {

    private val plain: Component = Component.text("Four")
    private val otherFont: Component = Component.text("Four").font(Key.key("gui", "ascent_5"))

    /** A window that records what is sent to it and answers [leaves]. */
    private class Window(private val leaves: Boolean = true) {
        val sent = mutableListOf<Component>()
        fun send(title: Component): Boolean {
            sent += title
            return leaves
        }
    }

    @Test
    fun `a changed title of a followed menu is sent once and remembered`() {
        val window = Window()

        val shown = TitleCompiler.resendIfChanged(true, plain, otherFont, window::send)

        assertEquals(listOf(otherFont), window.sent)
        assertEquals(otherFont, shown)
    }

    @Test
    fun `a view change that only changes the font still resends, the legacy text being identical`() {
        val window = Window()

        TitleCompiler.resendIfChanged(true, plain, otherFont, window::send)

        assertEquals(1, window.sent.size)
    }

    @Test
    fun `the same title on the next tick sends nothing`() {
        val window = Window()

        val shown = TitleCompiler.resendIfChanged(true, plain, Component.text("Four"), window::send)

        assertTrue(window.sent.isEmpty())
        assertSame(plain, shown)
    }

    @Test
    fun `a menu that does not follow its title never resends, whatever changed`() {
        val window = Window()

        val shown = TitleCompiler.resendIfChanged(false, plain, otherFont, window::send)

        assertTrue(window.sent.isEmpty())
        assertEquals(plain, shown)
    }

    @Test
    fun `a resend that did not leave is not remembered, so the next render retries`() {
        val window = Window(leaves = false)

        val shown = TitleCompiler.resendIfChanged(true, plain, otherFont, window::send)
        assertEquals(plain, shown)

        TitleCompiler.resendIfChanged(true, shown, otherFont, window::send)
        assertEquals(listOf(otherFont, otherFont), window.sent)
    }

    @Test
    fun `a session that never showed a title sends the first compiled one`() {
        val window = Window()

        val shown = TitleCompiler.resendIfChanged(true, null, plain, window::send)

        assertEquals(listOf(plain), window.sent)
        assertEquals(plain, shown)
        assertNull(TitleCompiler.resendIfChanged(false, null, plain, window::send), "not followed: nothing to remember")
    }

    @Test
    fun `the auto-refresh waits for the minimum interval since the last resend`() {
        val tick = 50_000_000L
        assertFalse(TitleCompiler.withinMinInterval(null, minTicks = 10), "nothing sent yet: send")
        assertTrue(TitleCompiler.withinMinInterval(9 * tick, minTicks = 10))
        assertFalse(TitleCompiler.withinMinInterval(10 * tick, minTicks = 10))
        assertFalse(TitleCompiler.withinMinInterval(0, minTicks = 0), "interval 0: never waits")
    }

    @Test
    fun `a typed window we know nothing about is not assumed to show the compiled title`() {
        // lastTitle stays null for such a window: the first followed render sends, and only a send that left is remembered.
        val window = Window(leaves = false)

        assertNull(TitleCompiler.resendIfChanged(true, null, plain, window::send))
        assertEquals(1, window.sent.size)
    }

    @Test
    fun `a view change compares the Component we sent, not the legacy text of the window`() {
        // Our window: the Component we sent is authoritative, the legacy text is not even read.
        assertTrue(GuiFactory.titleNeedsSending(plain, shownLegacy = "Four", title = otherFont))
        assertFalse(GuiFactory.titleNeedsSending(plain, shownLegacy = "something else", title = Component.text("Four")))
        // A window that is not ours: legacy text is all there is.
        assertFalse(GuiFactory.titleNeedsSending(null, shownLegacy = "Four", title = plain))
        assertTrue(GuiFactory.titleNeedsSending(null, shownLegacy = "Repair & Name", title = plain))
    }
}
