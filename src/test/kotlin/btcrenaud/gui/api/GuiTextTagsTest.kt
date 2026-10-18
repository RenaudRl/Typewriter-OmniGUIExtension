package btcrenaud.gui.api

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What validation holds as "interpreted in game". Only the part decided without a server is covered:
 * tags the engine disables, tags the engine owns, standard tags and ours.
 */
class GuiTextTagsTest {

    @Test
    fun `newline and br are unknown because the engine disables them`() {
        assertFalse(GuiText.isKnownTag("newline"))
        assertFalse(GuiText.isKnownTag("BR"))
    }

    @Test
    fun `engine tags and standard tags are known`() {
        assertTrue(GuiText.isKnownTag("confirmation_key"))
        assertTrue(GuiText.isKnownTag("line"))
        assertTrue(GuiText.isKnownTag("red"))
        assertTrue(GuiText.isKnownTag("Gradient"))
    }

    @Test
    fun `gui_line is a known tag and never a placeholder`() {
        assertTrue(GuiText.isKnownTag("gui_line"))
        assertFalse(GuiText.isPlaceholder("gui_line"))
    }

    @Test
    fun `a formatting tag is never a placeholder`() {
        assertFalse(GuiText.isPlaceholder("bold"))
        assertFalse(GuiText.isPlaceholder("line"))
        assertFalse(GuiText.isPlaceholder("font"))
    }
}
