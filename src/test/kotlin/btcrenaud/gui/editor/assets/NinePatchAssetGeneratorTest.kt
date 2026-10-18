package btcrenaud.gui.editor.assets

import btcrenaud.gui.editor.assets.NinePatchAssetGenerator.Insets
import com.google.gson.JsonObject
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The key of a nine-patch texture is computed twice: here, which GENERATES the texture, and in the web
 * editor (`ninePatch.ts`), which writes the font that cites it. A divergence makes the font point to a
 * missing texture. Goldens SHARED with `gui-editor-web/src/model/ninePatch.test.ts` (F2.6).
 */
class NinePatchAssetGeneratorTest {

    @Test
    fun `shared golden - fractional width truncated, negative margin at 0, absent margins at 4`() {
        val layer = JsonObject().apply {
            addProperty("src", "minecraft:gui/a.png")
            addProperty("width", 12.5)
            addProperty("height", 20)
            add("ninePatchInsets", JsonObject().apply {
                addProperty("top", 3)
                addProperty("right", -1)
            })
            addProperty("ninePatchEdgeMode", "repeat")
        }
        assertEquals("d8ce88e7", NinePatchAssetGenerator.key(layer))
    }

    @Test
    fun `shared golden - absent size and margins take the defaults`() {
        val layer = JsonObject().apply { addProperty("src", "minecraft:gui/a.png") }
        assertEquals("0bb37a0f", NinePatchAssetGenerator.key(layer))
    }

    private fun source(size: Int) = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
        // Left half red, right half blue: a stretch must keep both corners distinct.
        for (x in 0 until size) for (y in 0 until size) setRGB(x, y, if (x < size / 2) 0xFFFF0000.toInt() else 0xFF0000FF.toInt())
    }

    @Test
    fun `compose keeps the corners and fills the requested size`() {
        val image = assertNotNull(NinePatchAssetGenerator.compose(source(8), 20, 12, Insets(2, 2, 2, 2), "stretch", "stretch", true))
        assertEquals(20, image.width)
        assertEquals(12, image.height)
        assertEquals(0xFFFF0000.toInt(), image.getRGB(0, 0))
        assertEquals(0xFF0000FF.toInt(), image.getRGB(19, 11))
    }

    @Test
    fun `compose leaves the centre empty when the fill is off`() {
        val image = assertNotNull(NinePatchAssetGenerator.compose(source(8), 20, 12, Insets(2, 2, 2, 2), "stretch", "stretch", false))
        assertEquals(0, image.getRGB(10, 6) ushr 24)
    }

    @Test
    fun `compose refuses margins larger than the source`() {
        assertNull(NinePatchAssetGenerator.compose(source(8), 20, 12, Insets(5, 5, 5, 5), "stretch", "stretch", true) {})
    }
}
