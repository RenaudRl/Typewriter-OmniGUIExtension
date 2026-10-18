package btcrenaud.gui.viewport

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViewportSpecTest {

    private fun spec(contentWidth: Int = 8) =
        ViewportSpec("0a1b2c3d", "map", 4, 4, 2, 2, 2, contentWidth, 4, emptyList())

    private fun opaque(width: Int, height: Int) = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)

    @Test
    fun `positions - the last one sticks to the content edge`() {
        val spec = spec(contentWidth = 9)
        assertEquals(4, spec.columns)
        assertEquals(listOf(0, 2, 4, 5), (0 until spec.columns).map(spec::offsetX))
        assertEquals(1, spec.rows)
        assertEquals(4L * 4 * 4, spec.framePixels)
    }

    @Test
    fun `parse - ascent above the height is refused`() {
        val json = JsonParser.parseString(
            """{"key":"0a1b2c3d","name":"map","width":4,"height":4,"ascent":5,"items":[{"asset":"minecraft:gui/a.png","x":0,"y":0,"width":1,"height":1}]}""",
        )
        assertIs<ViewportSpec.Parsed.Refused>(ViewportSpec.parse(json))
    }

    @Test
    fun `parse - defaults, non-integer numbers and paths`() {
        fun parse(item: String, extra: String = "") = ViewportSpec.parse(JsonParser.parseString(
            """{"key":"0a1b2c3d","name":"map","width":4,"height":4,"ascent":2$extra,"items":[$item]}""",
        ))
        val valid = assertIs<ViewportSpec.Parsed.Valid>(parse("""{"asset":"minecraft:gui/a.png","x":0,"y":0,"width":1,"height":1}"""))
        assertEquals(ViewportSpec.DEFAULT_STEP, valid.spec.stepX)
        assertEquals(1, valid.spec.frameCount)
        assertIs<ViewportSpec.Parsed.Refused>(parse("""{"asset":"minecraft:../x.png","x":0,"y":0,"width":1,"height":1}"""))
        assertIs<ViewportSpec.Parsed.Refused>(parse("""{"asset":"minecraft:gui/a.png","x":0.5,"y":0,"width":1,"height":1}"""))
        assertIs<ViewportSpec.Parsed.Refused>(parse("""{"ninepatch":"../../x","x":0,"y":0,"width":1,"height":1}"""))
        val ninePatch = assertIs<ViewportSpec.Parsed.Valid>(parse("""{"ninepatch":"0a1b2c3d","x":0,"y":0,"width":1,"height":1}"""))
        assertEquals(ViewportSource.NinePatch("0a1b2c3d"), ninePatch.spec.items.single().source)
    }

    @Test
    fun `parse - an element wider than the source bound is refused`() {
        val json = JsonParser.parseString(
            """{"key":"0a1b2c3d","name":"map","width":4,"height":4,"ascent":2,"items":[{"asset":"minecraft:gui/a.png","x":0,"y":0,"width":1025,"height":1}]}""",
        )
        assertIs<ViewportSpec.Parsed.Refused>(ViewportSpec.parse(json))
    }

    @Test
    fun `parse - too many positions is refused before any image`() {
        val json = JsonObject().apply {
            addProperty("key", "0a1b2c3d"); addProperty("name", "map")
            addProperty("width", 16); addProperty("height", 16); addProperty("ascent", 0)
            addProperty("contentWidth", 4096); addProperty("stepX", 1)
            add("items", JsonArray())
        }
        val refused = assertIs<ViewportSpec.Parsed.Refused>(ViewportSpec.parse(json))
        assertTrue(refused.reason.contains("positions"))
    }

    @Test
    fun `parse - a key or a name that could be a path is refused`() {
        fun parse(key: String, name: String) = ViewportSpec.parse(JsonParser.parseString(
            """{"key":"$key","name":"$name","width":4,"height":4,"ascent":2,"items":[]}""",
        ))
        assertIs<ViewportSpec.Parsed.Refused>(parse("../../x", "map"))
        assertIs<ViewportSpec.Parsed.Refused>(parse("0a1b2c3d", "a/b"))
    }

    @Test
    fun `safe image - a huge header is refused without allocation`() {
        val small = ByteArrayOutputStream().also { ImageIO.write(opaque(4, 4), "PNG", it) }.toByteArray()
        assertEquals(4, SafeImages.read(small, 1024)?.width)
        assertNull(SafeImages.read(small, 3))
        assertNull(SafeImages.read(byteArrayOf(1, 2, 3), 1024))
    }

    @Test
    fun `frame - white component then a step back of its advance, position bounded`() {
        val frames = FrameSet("0a1b2c3d", "map", columns = 3, rows = 1, advances = listOf(5, 4, 2))
        assertEquals(2, frames.frame(9, 9))
        assertEquals(0, frames.frame(-1, 0))
        val (glyph, back) = frames.component(1, 0).children()
        assertEquals(net.kyori.adventure.text.format.NamedTextColor.WHITE, glyph.color())
        assertEquals("gui:viewport/0a1b2c3d", glyph.font()?.asString())
        assertEquals(btcrenaud.gui.editor.assets.MagicDigitFontGenerator.spaceComponent(-4), back)
    }
}
