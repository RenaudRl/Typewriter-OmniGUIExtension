package btcrenaud.gui.editor.assets

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.validation.TextContrast
import java.io.ByteArrayInputStream
import btcrenaud.gui.resourcepack.reader.PackTestFixtures
import org.junit.Assume
import java.nio.file.Files
import java.nio.file.LinkOption
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VanillaThemeTest {

    private val images = VanillaTheme.images()

    private fun pixel(name: String, x: Int, y: Int): Int = images.getValue(name).getRGB(x, y)

    @Test
    fun `the theme draws the nine base textures and the three demo pictures at the sizes the pack expects`() {
        val sizes = images.mapValues { (_, image) -> image.width to image.height }
        assertEquals(
            mapOf(
                "button_default" to (176 to 18), "button_hover" to (176 to 18), "panel_background" to (176 to 96),
                "slot_highlight" to (18 to 18), "scroll_up" to (18 to 18), "scroll_down" to (18 to 18),
                "tilemap_grid" to (176 to 90), "padding_1" to (1 to 8), "padding_8" to (8 to 8),
                "demo_frame" to (26 to 26), "demo_map" to (256 to 160), "demo_skill_tree" to (144 to 232),
            ),
            sizes,
        )
        assertEquals(VanillaTheme.NAMES, images.keys.toList())
    }

    @Test
    fun `a button is grey with a black outline and turns bluish with a white outline on hover`() {
        assertEquals(0xFF000000.toInt(), pixel("button_default", 0, 0))
        assertEquals(0xFF707070.toInt(), pixel("button_default", 80, 8))
        assertEquals(0xFFFFFFFF.toInt(), pixel("button_hover", 0, 0))
        assertEquals(0xFF7B80AE.toInt(), pixel("button_hover", 80, 8))
    }

    @Test
    fun `the panel keeps its four corner pixels transparent`() {
        listOf(0 to 0, 175 to 0, 0 to 95, 175 to 95).forEach { (x, y) -> assertEquals(0, pixel("panel_background", x, y) ushr 24) }
        assertEquals(0xFFC6C6C6.toInt(), pixel("panel_background", 88, 48))
    }

    @Test
    fun `the arrows point opposite ways`() {
        // Up: a single pixel at the tip (row 5), five wide at the base (row 13). Down: the other way round.
        assertEquals(0xFF404040.toInt(), pixel("scroll_up", 9, 5))
        assertEquals(0, pixel("scroll_up", 8, 5) ushr 24)
        assertEquals(0xFF404040.toInt(), pixel("scroll_up", 4, 13))
        assertEquals(0xFF404040.toInt(), pixel("scroll_down", 9, 13))
        assertEquals(0, pixel("scroll_down", 8, 13) ushr 24)
    }

    @Test
    fun `the tilemap draws a well from its very first pixel and one per slot after it`() {
        // The picture lies over the slots of a chest: the first well starts at (0, 0), the next at (18, 0).
        assertEquals(0xFF373737.toInt(), pixel("tilemap_grid", 0, 1))
        assertEquals(0xFF373737.toInt(), pixel("tilemap_grid", 18, 1))
        assertEquals(0xFF8B8B8B.toInt(), pixel("tilemap_grid", 9, 9))
        // 9 columns of 18 leave 14 pixels of background on the right.
        assertEquals(0xFFC6C6C6.toInt(), pixel("tilemap_grid", 170, 40))
    }

    @Test
    fun `the highlight is a half transparent white veil and the paddings draw nothing`() {
        assertEquals(128, pixel("slot_highlight", 9, 9) ushr 24)
        assertEquals(0, pixel("slot_highlight", 0, 0) ushr 24)
        for (name in listOf("padding_1", "padding_8")) {
            val image = images.getValue(name)
            for (y in 0 until image.height) for (x in 0 until image.width) assertEquals(0, image.getRGB(x, y) ushr 24)
        }
    }

    @Test
    fun `the demo frame has four distinct corners and edges that are not one flat colour`() {
        val corners = listOf(5 to 5, 20 to 5, 5 to 20, 20 to 20).map { (x, y) -> pixel("demo_frame", x, y) }
        assertEquals(4, corners.toSet().size, "one colour per corner")
        // Top edge between the corners (x 8..17, y 3): a groove and a rivet break the gold.
        assertTrue((8..17).map { pixel("demo_frame", it, 3) }.toSet().size > 1)
        // Centre: a checker, two colours.
        assertEquals(2, (8..17).flatMap { x -> (8..17).map { y -> pixel("demo_frame", x, y) } }.toSet().size)
        // The validator averages a nine-patch's whole source: white text on the frame must pass the 4.5:1 default.
        val frame = images.getValue("demo_frame")
        val backdrop = TextContrast.averageLuminance(frame, 0, 0, frame.width, frame.height)!!
        assertTrue(TextContrast.ratio(TextContrast.relativeLuminance(0xFFFFFF), backdrop.luminance) >= 4.5)
    }

    @Test
    fun `the demo pictures are opaque, so a scrolled frame never shows the container through`() {
        for (name in listOf("demo_frame", "demo_map", "demo_skill_tree")) {
            val image = images.getValue(name)
            for (y in 0 until image.height) for (x in 0 until image.width) assertEquals(255, image.getRGB(x, y) ushr 24, "$name ($x, $y)")
        }
    }

    @Test
    fun `the encoded textures read back as the drawn pictures`() {
        for ((name, bytes) in VanillaTheme.textures()) {
            val decoded = ImageIO.read(ByteArrayInputStream(bytes))
            val drawn = images.getValue(name)
            assertEquals(drawn.width to drawn.height, decoded.width to decoded.height, name)
            for (y in 0 until drawn.height) for (x in 0 until drawn.width) assertEquals(drawn.getRGB(x, y), decoded.getRGB(x, y), "$name ($x, $y)")
        }
    }

    @Test
    fun `the default assets are written once and an existing texture is left alone`() {
        EngineLoggerStub.install()
        val assets = Files.createTempDirectory("omnigui-theme")
        StandalonePackGenerator.ensureDefaultAssets(assets)
        for (name in VanillaTheme.NAMES) assertTrue(Files.isRegularFile(assets.resolve("generated/$name.png")), name)

        val replaced = assets.resolve("generated/button_default.png")
        Files.write(replaced, byteArrayOf(1, 2, 3))
        StandalonePackGenerator.ensureDefaultAssets(assets)
        assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(replaced))
    }

    @Test
    fun `a link in place of a texture is left as it is and not followed`() {
        EngineLoggerStub.install()
        val assets = Files.createTempDirectory("omnigui-theme")
        val elsewhere = Files.createTempDirectory("omnigui-elsewhere")
        Files.createDirectories(assets.resolve("generated"))
        val link = assets.resolve("generated/button_default.png")
        Assume.assumeTrue("this system lets the test create no link", PackTestFixtures.link(link, elsewhere))

        StandalonePackGenerator.ensureDefaultAssets(assets)

        assertFalse(Files.isRegularFile(link, LinkOption.NOFOLLOW_LINKS), "the link was not replaced by a file")
        assertEquals(0, Files.list(elsewhere).use { it.count() }, "nothing was written through the link")
        assertTrue(Files.isRegularFile(assets.resolve("generated/button_hover.png")), "the other textures are still written")
    }

    @Test
    fun `a texture is written whole and leaves no partial file`() {
        val dir = Files.createTempDirectory("omnigui-theme")

        assertTrue(StandalonePackGenerator.writeIfAbsent(dir.resolve("a.png"), byteArrayOf(1, 2, 3)))
        assertFalse(StandalonePackGenerator.writeIfAbsent(dir.resolve("a.png"), byteArrayOf(9)))

        assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(dir.resolve("a.png")))
        assertEquals(listOf("a.png"), Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList() })
    }
}
