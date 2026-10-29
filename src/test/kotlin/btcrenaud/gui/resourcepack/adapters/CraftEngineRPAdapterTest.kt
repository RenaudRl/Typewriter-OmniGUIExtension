package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.EngineLoggerStub
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Stands in for CraftEngine's `BitmapImage`: the adapter reads it by its public accessors. */
class FakeBitmapImage(
    private val declaredFile: String,
    private val rowCount: Int,
    private val columnCount: Int,
    private val pixelHeight: Int,
    private val codepoints: Array<IntArray>,
) {
    fun file(): String = declaredFile
    fun rows(): Int = rowCount
    fun columns(): Int = columnCount
    fun height(): Int = pixelHeight
    fun codepointAt(row: Int, column: Int): Int = codepoints[row][column]
}

class CraftEngineRPAdapterTest {

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    /** A [columns] x [rows] sheet of 10 x 10 cells; `opaque[row][column]` is how many columns of that cell hold a pixel. */
    private fun sheet(opaque: Array<IntArray>): ByteArray {
        val rows = opaque.size
        val columns = opaque[0].size
        val image = BufferedImage(10 * columns, 10 * rows, BufferedImage.TYPE_INT_ARGB)
        for (row in 0 until rows) for (column in 0 until columns) {
            for (x in 0 until opaque[row][column]) image.setRGB(column * 10 + x, row * 10 + 3, 0xFFFFFFFF.toInt())
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "PNG", it) }.toByteArray()
    }

    private fun adapter(
        images: Map<String, FakeBitmapImage>,
        textures: Map<String, ByteArray>,
        offsets: Map<Int, Int> = emptyMap(),
    ) = CraftEngineRPAdapter({ images }, { offsets }) { textures[it] }

    private val sword = FakeBitmapImage("ns:font/sword.png", 1, 1, 10, arrayOf(intArrayOf(0xE000)))
    private val grades = FakeBitmapImage("ns:font/grades.png", 2, 2, 10, arrayOf(intArrayOf(0xE010, 0xE011), intArrayOf(0xE012, 0)))

    @Test
    fun `nothing is known before the first refresh`() {
        val adapter = adapter(mapOf("ns:sword" to sword), mapOf("ns:font/sword.png" to sheet(arrayOf(intArrayOf(6)))))
        assertTrue(adapter.getGlyphs().isEmpty())
        assertTrue(adapter.getSheetGrids().isEmpty())
    }

    @Test
    fun `a glyph is measured from its texture as the client does, not given a fixed 16`() {
        val adapter = adapter(mapOf("ns:sword" to sword), mapOf("ns:font/sword.png" to sheet(arrayOf(intArrayOf(6)))))

        adapter.refresh()

        val glyph = adapter.getGlyphs().single()
        assertEquals('\uE000', glyph.unicode)
        assertEquals("ns:sword", glyph.id)
        assertEquals(10, glyph.width, "the drawn cell")
        assertEquals(7, glyph.advance, "6 opaque columns + 1 of spacing")
    }

    @Test
    fun `a texture scaled to its height scales the advance with the client's rounding`() {
        // 10 px cells drawn at 15 px: opaque width 3 -> (int)(0.5 + 3 * 1.5) = 5, advance 6.
        val scaled = FakeBitmapImage("ns:font/s.png", 1, 1, 15, arrayOf(intArrayOf(0xE000)))
        val adapter = adapter(mapOf("ns:s" to scaled), mapOf("ns:font/s.png" to sheet(arrayOf(intArrayOf(3)))))

        adapter.refresh()

        assertEquals(6, adapter.getGlyphs().single().advance)
    }

    @Test
    fun `every cell of a sheet is a glyph of its own width, and the empty cell is none`() {
        val adapter = adapter(
            mapOf("ns:grades" to grades),
            mapOf("ns:font/grades.png" to sheet(arrayOf(intArrayOf(2, 5), intArrayOf(9, 10)))),
        )

        adapter.refresh()

        val byChar = adapter.getGlyphs().associateBy { it.unicode }
        assertEquals(setOf('\uE010', '\uE011', '\uE012'), byChar.keys)
        assertEquals(3, byChar.getValue('\uE010').advance)
        assertEquals(6, byChar.getValue('\uE011').advance)
        assertEquals(10, byChar.getValue('\uE012').advance, "cell (1, 0): 9 opaque columns + 1")
        assertEquals("ns:grades", byChar.getValue('\uE010').id, "the first cell keeps the id of the image")
    }

    @Test
    fun `the offset characters advance by exactly their offset, backwards included`() {
        val adapter = adapter(emptyMap(), emptyMap(), offsets = mapOf(0xE100 to 8, 0xE101 to -8))

        adapter.refresh()

        val byChar = adapter.getGlyphs().associateBy { it.unicode }
        assertEquals(8, byChar.getValue('\uE100').advance)
        assertEquals(-8, byChar.getValue('\uE101').advance)
    }

    @Test
    fun `only a sheet is listed in the sheet grids, by its declared path`() {
        val adapter = adapter(
            mapOf("ns:sword" to sword, "ns:grades" to grades),
            mapOf(
                "ns:font/sword.png" to sheet(arrayOf(intArrayOf(6))),
                "ns:font/grades.png" to sheet(arrayOf(intArrayOf(2, 5), intArrayOf(9, 10))),
            ),
        )

        adapter.refresh()

        val grids = adapter.getSheetGrids()
        assertEquals(setOf("ns:font/grades.png"), grids.keys)
        assertEquals(2 to 2, grids.getValue("ns:font/grades.png").let { it.rows to it.columns })
    }

    @Test
    fun `the texture of a glyph of a sheet is its first cell only`() {
        val adapter = adapter(mapOf("ns:grades" to grades), mapOf("ns:font/grades.png" to sheet(arrayOf(intArrayOf(2, 5), intArrayOf(9, 10)))))
        adapter.refresh()

        val png = assertNotNull(adapter.getGlyphTexture("ns:grades"))

        val cell = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(10 to 10, cell.width to cell.height)
        assertNull(adapter.getGlyphTexture("ns:unknown"))
    }

    @Test
    fun `an image whose texture cannot be read is left out, the others stay`() {
        val adapter = adapter(
            mapOf("ns:sword" to sword, "ns:grades" to grades),
            mapOf("ns:font/sword.png" to sheet(arrayOf(intArrayOf(6)))),
        )

        adapter.refresh()

        assertEquals(setOf('\uE000'), adapter.getGlyphs().map { it.unicode }.toSet())
    }

    @Test
    fun `a second refresh replaces the first snapshot`() {
        val images = mutableMapOf<String, FakeBitmapImage>("ns:sword" to sword)
        val adapter = CraftEngineRPAdapter({ images }, { emptyMap() }) { sheet(arrayOf(intArrayOf(6))) }
        adapter.refresh()
        images.clear()

        adapter.refresh()

        assertTrue(adapter.getGlyphs().isEmpty())
    }

    @Test
    fun `it is not available without a running server`() {
        assertEquals(false, CraftEngineRPAdapter().isAvailable())
    }
}
