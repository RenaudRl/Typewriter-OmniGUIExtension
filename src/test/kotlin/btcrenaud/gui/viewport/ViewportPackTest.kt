package btcrenaud.gui.viewport

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.GuiFonts
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ViewportPackTest {

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    private val warnings = mutableListOf<String>()

    /** 36 x 36 window over a 72 x 36 world, 18 px steps: three columns, one row. */
    private fun spec(key: String = "0a1b2c3d", name: String = "map") = ViewportSpec(
        key = key, name = name, width = 36, height = 36, ascent = 30, stepX = 18, stepY = 18,
        contentWidth = 72, contentHeight = 36,
        items = listOf(ViewportItem(ViewportSource.Asset("test:half"), 0, 0, 72, 36)),
    )

    /** Left pixel red, right pixel blue: scaled over the 72 px world, red on the left half, blue on the right. */
    private fun half(): BufferedImage = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, Color.RED.rgb)
        setRGB(1, 0, Color.BLUE.rgb)
    }

    private fun png(image: BufferedImage): ByteArray = ByteArrayOutputStream().also { ImageIO.write(image, "PNG", it) }.toByteArray()

    private val sources: (ViewportSource) -> ByteArray? = { if (it == ViewportSource.Asset("test:half")) png(half()) else null }

    @Test
    fun `the sheet stacks the frames and cuts the world at the window`() {
        val sheet = ViewportSheet.compose(spec()) { half() }

        assertEquals(36, sheet.width)
        assertEquals(108, sheet.height, "three frames of 36 px")
        assertEquals(Color.RED.rgb, sheet.getRGB(0, 0), "frame 0 shows the left of the world")
        assertEquals(Color.RED.rgb, sheet.getRGB(35, 0))
        assertEquals(Color.RED.rgb, sheet.getRGB(17, 36), "frame 1 is shifted by one step: the red/blue edge is at x = 18")
        assertEquals(Color.BLUE.rgb, sheet.getRGB(18, 36))
        assertEquals(Color.BLUE.rgb, sheet.getRGB(0, 72), "the last frame is flush with the right edge of the world")
        assertEquals(listOf(37, 37, 37), ViewportSheet.advances(sheet, spec()), "an opaque 36 px frame advances 36 + 1")
    }

    @Test
    fun `the provider lists one character per frame in one column`() {
        val provider = ViewportSheet.provider(spec())

        assertEquals("gui:viewport/0a1b2c3d.png", provider.get("file").asString)
        assertEquals(30, provider.get("ascent").asInt)
        assertEquals(36, provider.get("height").asInt)
        assertEquals((0..2).map { FrameSet.char(it) }, provider.getAsJsonArray("chars").map { it.asString })
    }

    @Test
    fun `build gives the font, the sheet and the frames of a viewport`() {
        val built = ViewportPack.build(listOf(spec()), sources, warnings::add)

        assertTrue(warnings.isEmpty(), warnings.toString())
        assertEquals(setOf(GuiFonts.viewport("0a1b2c3d")), built.fonts.keys)
        val sheet = ImageIO.read(ByteArrayInputStream(assertNotNull(built.textures[ViewportSheet.zipPath("0a1b2c3d")])))
        assertEquals(36, sheet.width)
        assertEquals(108, sheet.height)
        assertEquals(FrameSet("0a1b2c3d", "map", columns = 3, rows = 1, advances = listOf(37, 37, 37)), built.frames["0a1b2c3d"])
    }

    @Test
    fun `an exact duplicate is baked once, a same key with another content is dropped with a warning`() {
        val other = spec().copy(stepX = 36)
        val built = ViewportPack.build(listOf(spec(), spec(), other), sources, warnings::add)

        assertEquals(1, built.frames.size)
        assertEquals(3, built.frames.getValue("0a1b2c3d").columns, "the first one is the one kept")
        assertEquals(1, warnings.size, warnings.toString())
        assertTrue(warnings.single().contains("same key"))
    }

    @Test
    fun `a missing source leaves the element out and still bakes the viewport`() {
        val built = ViewportPack.build(listOf(spec()), { null }, warnings::add)

        assertEquals(setOf("0a1b2c3d"), built.frames.keys)
        assertEquals(listOf(1, 1, 1), built.frames.getValue("0a1b2c3d").advances, "nothing drawn: the empty advance")
        assertTrue(warnings.single().contains("test:half"), warnings.toString())
    }

    @Test
    fun `the total atlas budget drops the viewports that exceed it`() {
        // 256 x 256 x 16 frames = 1 Mpx each: the default budget of 4 Mpx holds four of them.
        fun big(key: String) = ViewportSpec(key, "big$key", 256, 256, 200, 18, 18, 256, 526, emptyList())
        val keys = listOf("00000001", "00000002", "00000003", "00000004", "00000005")

        val built = ViewportPack.build(keys.map(::big), sources, warnings::add)

        assertEquals(keys.take(4).toSet(), built.frames.keys)
        assertTrue(warnings.single().contains("00000005") && warnings.single().contains("viewportMaxPixelsTotal"), warnings.toString())
    }

    @Test
    fun `specsOf reports a refused specification and keeps the valid ones`() {
        val entry = com.google.gson.JsonParser.parseString(
            """{"id":"menu_a","_compiled_viewports":[
                {"key":"0a1b2c3d","name":"map","width":36,"height":36,"ascent":30,"contentWidth":72,"contentHeight":36,
                 "items":[{"asset":"test:half","x":0,"y":0,"width":72,"height":36}]},
                {"key":"nothex!!","name":"bad","width":36,"height":36,"ascent":30,"items":[]}
            ]}""",
        ).asJsonObject

        val specs = ViewportPack.specsOf(entry, warnings::add)

        assertEquals(listOf("0a1b2c3d"), specs.map { it.key })
        assertTrue(warnings.single().contains("menu_a"), warnings.toString())
    }
}
