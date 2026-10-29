package btcrenaud.gui.resourcepack

import java.awt.Transparency
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.awt.image.ComponentColorModel
import java.awt.image.DataBuffer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SheetGridTest {

    private fun png(image: BufferedImage) = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()

    private fun cellSize(bytes: ByteArray): Pair<Int, Int> {
        val image = assertNotNull(ImageIO.read(ByteArrayInputStream(bytes)), "the cell must be a readable PNG")
        return image.width to image.height
    }

    @Test
    fun `a single-cell texture is returned as is`() {
        val bytes = png(BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB))

        assertContentEquals(bytes, SheetGrid(1, 1).firstCell(bytes))
    }

    @Test
    fun `the first cell of an ARGB sheet is a readable PNG of one cell`() {
        val bytes = png(BufferedImage(28, 14, BufferedImage.TYPE_INT_ARGB))

        assertEquals(7 to 7, cellSize(SheetGrid(rows = 2, columns = 4).firstCell(bytes)))
    }

    @Test
    fun `the first cell of a grey and alpha sheet is a readable PNG, never empty`() {
        val model = ComponentColorModel(
            ColorSpace.getInstance(ColorSpace.CS_GRAY), true, false, Transparency.TRANSLUCENT, DataBuffer.TYPE_BYTE,
        )
        val sheet = BufferedImage(model, model.createCompatibleWritableRaster(16, 8), false, null)

        assertEquals(8 to 8, cellSize(SheetGrid(rows = 1, columns = 2).firstCell(png(sheet))))
    }
}
