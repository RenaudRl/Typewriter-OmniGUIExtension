package btcrenaud.gui.editor.validation

import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** WCAG arithmetic behind `text.contrast.low`. */
class TextContrastTest {

    @Test
    fun `white on black is the maximum ratio of 21`() {
        assertEquals(21.0, TextContrast.ratio(0xFFFFFF, 0x000000), 1e-9)
    }

    @Test
    fun `the ratio does not depend on which colour is the text`() {
        assertEquals(TextContrast.ratio(0xFFFFFF, 0x707070), TextContrast.ratio(0x707070, 0xFFFFFF), 1e-12)
    }

    @Test
    fun `two equal colours give a ratio of 1`() {
        assertEquals(1.0, TextContrast.ratio(0x3B4252, 0x3B4252), 1e-12)
    }

    @Test
    fun `white on the vanilla button grey 707070 reads 4,95`() {
        // The brief estimated 4.7; the WCAG formula gives 4.95, which the 4.5 default accepts.
        assertEquals(4.95, TextContrast.ratio(0xFFFFFF, 0x707070), 0.01)
    }

    @Test
    fun `white on the vanilla background C6C6C6 stays under 2`() {
        assertTrue(TextContrast.ratio(0xFFFFFF, 0xC6C6C6) < 2.0)
    }

    @Test
    fun `white on the vanilla hover blue-grey 7B80AE falls under 4,5`() {
        assertTrue(TextContrast.ratio(0xFFFFFF, 0x7B80AE) < 4.5)
    }

    @Test
    fun `average luminance of a flat image is that of its colour`() {
        val image = flat(4, 4, 0xFF707070.toInt())
        val backdrop = assertNotNull(TextContrast.averageLuminance(image, 0, 0, 4, 4))
        assertEquals(TextContrast.relativeLuminance(0x707070), backdrop.luminance, 1e-9)
        assertEquals(1.0, backdrop.coverage, 1e-9)
    }

    @Test
    fun `a translucent pixel shows the container behind it`() {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0xFFFFFFFF.toInt())
        image.setRGB(1, 0, 0x40000000) // black at 64/255 alpha, over #C6C6C6: 198 * 191 / 255 = 148.3, rounded to 148
        val backdrop = assertNotNull(TextContrast.averageLuminance(image, 0, 0, 2, 1))
        assertEquals((1.0 + TextContrast.relativeLuminance(0x949494)) / 2, backdrop.luminance, 1e-9)
        assertEquals((1.0 + 64 / 255.0) / 2, backdrop.coverage, 1e-9)
    }

    @Test
    fun `a fully transparent region is the container background and no paint`() {
        val backdrop = assertNotNull(TextContrast.averageLuminance(flat(3, 3, 0x00FFFFFF), 0, 0, 3, 3))
        assertEquals(TextContrast.relativeLuminance(TextContrast.CONTAINER_BACKGROUND), backdrop.luminance, 1e-9)
        assertEquals(0.0, backdrop.coverage, 0.0)
    }

    @Test
    fun `a pixel inside the hole is not drawn and shows the container`() {
        val backdrop = assertNotNull(TextContrast.averageLuminance(flat(4, 4, 0xFFFFFFFF.toInt()), 0, 0, 4, 4, hole = intArrayOf(1, 1, 3, 3)))
        val expected = (12 * TextContrast.relativeLuminance(0xFFFFFF) + 4 * TextContrast.relativeLuminance(TextContrast.CONTAINER_BACKGROUND)) / 16
        assertEquals(expected, backdrop.luminance, 1e-9)
        assertEquals(12.0 / 16, backdrop.coverage, 1e-9)
    }

    @Test
    fun `an empty or out of range region has no backdrop`() {
        assertNull(TextContrast.averageLuminance(flat(3, 3, 0xFFFFFFFF.toInt()), 5, 5, 9, 9))
    }

    private fun flat(width: Int, height: Int, argb: Int) =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { image ->
            for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, argb)
        }
}
