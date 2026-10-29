package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.font.GuiTagResolvers
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The Nexo and ItemsAdder adapters, fed by the declarations their reader would take from the plugin. */
class PluginGlyphAdaptersTest {

    private val first = 0xE200
    private val second = 0xE201

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    private fun png(width: Int, height: Int, opaqueColumns: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until opaqueColumns) image.setRGB(x, 0, 0xFFFFFFFF.toInt())
        return ByteArrayOutputStream().also { ImageIO.write(image, "PNG", it) }.toByteArray()
    }

    // ─── Nexo ─────────────────────────────────────────────────────────────

    private fun nexoGlyph(id: String, file: String, height: Int, vararg rows: List<Int>) =
        BitmapGlyphScan.Declaration("nexo:$id", id, file, height, rows.toList())

    @Test
    fun `a Nexo glyph is measured from its texture`() {
        val adapter = NexoRPAdapter({ listOf(nexoGlyph("coin", "nexo:glyphs/coin.png", 8, listOf(first))) }, { png(8, 8, 5) })

        adapter.refresh()

        val glyph = adapter.getGlyphs().single()
        assertEquals("nexo:coin", glyph.id)
        assertEquals(first, glyph.unicode.code)
        assertEquals(6, glyph.advance, "5 opaque columns + 1 of spacing")
        assertEquals(1, adapter.getAssets().size)
    }

    @Test
    fun `a Nexo glyph of several characters is a sheet, each character its own cell`() {
        val sheet = nexoGlyph("sheet", "nexo:glyphs/sheet.png", 8, listOf(first, second))
        val adapter = NexoRPAdapter({ listOf(sheet) }, { png(16, 8, 3) })

        adapter.refresh()

        assertEquals(setOf(first, second), adapter.getGlyphs().map { it.unicode.code }.toSet())
        val grid = adapter.getSheetGrids().getValue("nexo:glyphs/sheet.png")
        assertEquals(1 to 2, grid.rows to grid.columns)
        assertEquals(1, adapter.getAssets().size, "the editor lists the glyph once")
        assertNotNull(adapter.getGlyphTexture("nexo:sheet"))
    }

    @Test
    fun `a Nexo glyph with no readable texture is left out`() {
        val adapter = NexoRPAdapter({ listOf(nexoGlyph("coin", "nexo:glyphs/coin.png", 8, listOf(first))) }, { null })

        adapter.refresh()

        assertTrue(adapter.getGlyphs().isEmpty())
    }

    @Test
    fun `a Nexo that fails to enumerate keeps the previous snapshot`() {
        var fail = false
        val adapter = NexoRPAdapter({ if (fail) error("nexo is reloading") else listOf(nexoGlyph("coin", "nexo:c.png", 8, listOf(first))) }, { png(8, 8, 5) })
        adapter.refresh()
        fail = true

        adapter.refresh()

        assertEquals(1, adapter.getGlyphs().size)
    }

    // ─── ItemsAdder ───────────────────────────────────────────────────────

    @Test
    fun `an ItemsAdder font image keeps the width ItemsAdder reports`() {
        val adapter = ItemsAdderRPAdapter({ listOf(ItemsAdderGlyphReader.Image("iaglyphs:coin", first, 9, 11)) })

        adapter.refresh()

        val glyph = adapter.getGlyphs().single()
        assertEquals("iaglyphs:coin", glyph.id)
        assertEquals("coin", glyph.name)
        assertEquals(9 to 11, glyph.width to glyph.height, "not the 16 x 16 that used to be assumed")
        assertEquals(null, glyph.advance, "width + 1: ItemsAdder does not tell the opaque width")
    }

    @Test
    fun `an ItemsAdder character outside the base plane or at zero is not a glyph`() {
        val adapter = ItemsAdderRPAdapter({
            listOf(
                ItemsAdderGlyphReader.Image("a:high", 0x1F600, 8, 8),
                ItemsAdderGlyphReader.Image("a:nul", 0, 8, 8),
                ItemsAdderGlyphReader.Image("a:ok", first, 8, 8),
            )
        })

        adapter.refresh()

        assertEquals(listOf("a:ok"), adapter.getGlyphs().map { it.id })
    }

    // ─── What the title measure does with them ───────────────────────────

    private class Fixed(override val providerId: String, private val glyphs: List<GlyphInfo>) : ResourcePackProvider {
        override val displayName = providerId
        override val priority = 10
        override fun isAvailable() = true
        override fun getGlyphs() = glyphs
        override fun getGlyphTexture(glyphId: String): ByteArray? = null
        override fun getGlyphWidths() = emptyMap<Int, Int>()
        override fun getAssets() = emptyList<btcrenaud.gui.resourcepack.AssetInfo>()
    }

    @Test
    fun `the title measure uses the advance of a glyph when it has one, else its width plus one`() {
        val registry = ResourcePackRegistry().apply {
            register(
                Fixed(
                    "fixed",
                    listOf(
                        GlyphInfo("a", "a", "", first.toChar(), 10, 8, advance = 7),
                        GlyphInfo("shift", "shift", "", second.toChar(), -8, 0, advance = -8),
                        GlyphInfo("plain", "plain", "", (second + 1).toChar(), 10, 8),
                    ),
                ),
            )
        }

        val advances = GuiTagResolvers.glyphAdvances(registry)

        assertEquals(7, advances[first])
        assertEquals(-8, advances[second])
        assertEquals(11, advances[second + 1])
    }
}
