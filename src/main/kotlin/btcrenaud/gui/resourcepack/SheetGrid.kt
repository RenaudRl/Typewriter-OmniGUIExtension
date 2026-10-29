package btcrenaud.gui.resourcepack

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * Cell split of a glyph texture (`BitmapImage.rows` x `columns` on the CraftEngine side).
 *
 * A sheet holds several glyphs; the compiled title only draws one, the cell (0, 0) —
 * `BitmapImage.codepointAt(0, 0)`. Whatever reuses the texture outside its original font
 * (`gui:ascent_<n>` font, editor preview) must keep that split: read as ONE cell, the whole sheet
 * is scaled by `height / image height` and a 28 x 7 grade comes out as a 2 px line.
 */
data class SheetGrid(val rows: Int, val columns: Int) {

    /** True when the texture holds several cells; otherwise it is its own glyph. */
    val isSheet: Boolean get() = rows > 1 || columns > 1

    /**
     * The PNG bytes of cell (0, 0) of [png] — those of [png] as is for a single-cell texture or
     * one the image does not split.
     */
    fun firstCell(png: ByteArray): ByteArray {
        if (!isSheet) return png
        val image = ImageIO.read(ByteArrayInputStream(png)) ?: return png
        val cellWidth = image.width / columns.coerceAtLeast(1)
        val cellHeight = image.height / rows.coerceAtLeast(1)
        if (cellWidth <= 0 || cellHeight <= 0) return png
        val cell = image.getSubimage(0, 0, cellWidth, cellHeight)
        return encode(cell) ?: encode(toArgb(cell)) ?: png
    }

    // ImageIO.write answers false, writing nothing, when no PNG writer takes the image type (a custom grey + alpha
    // sheet): the route then served an empty 200.
    private fun encode(image: BufferedImage): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (ImageIO.write(image, "png", out) && out.size() > 0) out.toByteArray() else null
    }

    private fun toArgb(image: BufferedImage): BufferedImage =
        BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB).also { argb ->
            argb.createGraphics().apply { drawImage(image, 0, 0, null); dispose() }
        }
}
