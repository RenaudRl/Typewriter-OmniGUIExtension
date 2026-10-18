package btcrenaud.gui.resourcepack

import java.awt.image.BufferedImage
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Glyph width of a bitmap as the client computes it (`BitmapProvider`), and the pack path guard. */
class BitmapGlyphWidthTest {
    /** [width] x [height] image, opaque up to column [opaqueColumns] (excluded) of each cell. */
    private fun image(width: Int, height: Int, cellWidth: Int = width, opaqueColumns: Int = cellWidth): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until width) {
            if (x % cellWidth >= opaqueColumns) continue
            for (y in 0 until height) image.setRGB(x, y, 0xFFFF8000.toInt())
        }
        return image
    }

    @Test
    fun `a full texture at scale 1 keeps its width`() {
        assertEquals(16, BitmapGlyphWidth.of(image(16, 16), rows = 1, columns = 1, height = 16))
    }

    @Test
    fun `a banner set to height 8 shrinks in the same proportion`() {
        assertEquals(48, BitmapGlyphWidth.of(image(96, 16), rows = 1, columns = 1, height = 8))
    }

    @Test
    fun `transparent columns on the right do not count`() {
        assertEquals(10, BitmapGlyphWidth.of(image(16, 16, opaqueColumns = 10), rows = 1, columns = 1, height = 16))
    }

    @Test
    fun `rounding follows the client, int of 0,5 plus width times scale`() {
        // 5 columns at scale 7/16 = 2.1875 -> (int)(2.6875) = 2.
        assertEquals(2, BitmapGlyphWidth.of(image(16, 16, opaqueColumns = 5), rows = 1, columns = 1, height = 7))
    }

    @Test
    fun `a grid is measured cell by cell`() {
        assertEquals(6, BitmapGlyphWidth.of(image(16, 8, cellWidth = 8, opaqueColumns = 6), rows = 1, columns = 2, height = 8))
    }

    @Test
    fun `a fully transparent cell has a zero width`() {
        assertEquals(0, BitmapGlyphWidth.of(image(16, 16, opaqueColumns = 0), rows = 1, columns = 1, height = 16))
    }

    @Test
    fun `the client draws the whole cell but advances by the last opaque column plus one`() {
        val metrics = BitmapGlyphWidth.metrics(image(128, 128, opaqueColumns = 100), rows = 1, columns = 1, height = 128)
        assertEquals(128, metrics.drawnWidth)
        assertEquals(101, metrics.advance)
    }

    @Test
    fun `an empty cell is drawn whole and advances by the spacing only`() {
        val metrics = BitmapGlyphWidth.metrics(image(16, 16, opaqueColumns = 0), rows = 1, columns = 1, height = 16)
        assertEquals(16, metrics.drawnWidth)
        assertEquals(1, metrics.advance)
    }

    @Test
    fun `a grid draws the width of a cell, not that of the image`() {
        val metrics = BitmapGlyphWidth.metrics(image(16, 8, cellWidth = 8, opaqueColumns = 6), rows = 1, columns = 2, height = 8)
        assertEquals(8, metrics.drawnWidth)
        assertEquals(7, metrics.advance)
    }

    // ─── PackPathGuard: under the root, or nothing ────────────────────────────

    private val root = Files.createTempDirectory("guard").toAbsolutePath().normalize()

    @Test
    fun `a plain relative path resolves under the root`() {
        assertEquals(root.resolve("assets/minecraft/textures/a.png"), PackPathGuard.resolveUnder(root, "assets/minecraft/textures/a.png"))
    }

    @Test
    fun `escapes, absolute paths, backslashes and drive letters are refused`() {
        for (hostile in listOf("", "..", "../x", "a/../../x", "a/..", "/etc/x", "a\\b", "C:\\x", "C:x", "a\u0000b", "..\\x")) {
            assertNull(PackPathGuard.resolveUnder(root, hostile), "relative=[$hostile]")
        }
    }

    @Test
    fun `dots inside a name are not parent segments`() {
        assertEquals(root.resolve("a..b/c.png"), PackPathGuard.resolveUnder(root, "a..b/c.png"))
    }
}
