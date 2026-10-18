package btcrenaud.gui.resourcepack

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
        return ByteArrayOutputStream().also { ImageIO.write(cell, "png", it) }.toByteArray()
    }
}
