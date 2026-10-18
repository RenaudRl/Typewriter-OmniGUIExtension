package btcrenaud.gui.editor.assets

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextureIdsTest {

    @Test
    fun `valid identifiers`() {
        assertTrue(TextureIds.isValid("gui/ninepatch/abc.png"))
        assertTrue(TextureIds.isValid("minecraft:gui/custom/icon_1.png"))
        assertTrue(TextureIds.isValid("emoji:font/emoji/blue_heart.png"))
    }

    @Test
    fun `refused identifiers`() {
        assertFalse(TextureIds.isValid("C:\\plugins\\gui\\a.png"), "Windows path")
        assertFalse(TextureIds.isValid("minecraft:gui/Icon.png"), "uppercase")
        assertFalse(TextureIds.isValid("minecraft:gui/my icon.png"), "space")
        assertFalse(TextureIds.isValid("minecraft:gui/a"), "no .png")
        assertFalse(TextureIds.isValid("minecraft:../a.png"), "parent segment")
        assertFalse(TextureIds.isValid(""), "empty")
    }

    @Test
    fun `font names and zip paths of the dedicated fonts`() {
        assertEquals("gui:ascent_5", GuiFonts.ascent(5).asString())
        assertEquals("gui:ascent_neg3", GuiFonts.ascent(-3).asString())
        assertEquals("assets/gui/font/space.json", GuiFonts.zipPath(GuiFonts.SPACE))
        assertEquals("assets/gui/font/ascent_neg3.json", GuiFonts.zipPath(GuiFonts.ascent(-3)))
    }
}
