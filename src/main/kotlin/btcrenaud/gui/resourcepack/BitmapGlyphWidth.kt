package btcrenaud.gui.resourcepack

import java.awt.image.BufferedImage

/**
 * On-screen measures, in GUI pixels, of a `bitmap` font provider glyph: the client's own
 * computation (`BitmapProvider.Definition.load`).
 *
 * The client keeps two things apart:
 *  - it DRAWS the whole cell, scaled by `height / cell height` ([Metrics.drawnWidth]);
 *  - it ADVANCES the cursor by the last non-transparent column, scaled the same way and rounded
 *    by `(int)(0.5 + width * scale)`, plus one pixel of spacing ([Metrics.advance]).
 */
object BitmapGlyphWidth {

    /** [drawnWidth]: width of the drawn cell; [advance]: cursor advance, spacing included. */
    data class Metrics(val drawnWidth: Int, val advance: Int)

    /** Width of the opaque part, without the one-pixel spacing (see [metrics] for the advance). */
    fun of(image: BufferedImage, rows: Int, columns: Int, height: Int, row: Int = 0, column: Int = 0): Int {
        val cellWidth = image.width / columns.coerceAtLeast(1)
        val cellHeight = image.height / rows.coerceAtLeast(1)
        if (cellWidth <= 0 || cellHeight <= 0) return 0
        val scale = height.toFloat() / cellHeight
        return scaled(opaqueWidth(image, cellWidth, cellHeight, row, column), scale)
    }

    fun metrics(image: BufferedImage, rows: Int, columns: Int, height: Int, row: Int = 0, column: Int = 0): Metrics {
        val cellWidth = image.width / columns.coerceAtLeast(1)
        val cellHeight = image.height / rows.coerceAtLeast(1)
        if (cellWidth <= 0 || cellHeight <= 0) return Metrics(0, 1)
        val scale = height.toFloat() / cellHeight
        return Metrics(
            drawnWidth = scaled(cellWidth, scale),
            advance = of(image, rows, columns, height, row, column) + 1,
        )
    }

    private fun scaled(width: Int, scale: Float): Int = (0.5f + width * scale).toInt()

    /** Rightmost column holding a non-transparent pixel, + 1; 0 for an empty cell. */
    private fun opaqueWidth(image: BufferedImage, cellWidth: Int, cellHeight: Int, row: Int, column: Int): Int {
        for (x in cellWidth - 1 downTo 0) {
            for (y in 0 until cellHeight) {
                val alpha = image.getRGB(column * cellWidth + x, row * cellHeight + y) ushr 24
                if (alpha != 0) return x + 1
            }
        }
        return 0
    }
}
