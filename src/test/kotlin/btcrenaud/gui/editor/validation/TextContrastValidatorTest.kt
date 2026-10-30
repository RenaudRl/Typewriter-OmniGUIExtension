package btcrenaud.gui.editor.validation

import btcrenaud.gui.ButtonTextStyle
import com.google.gson.JsonParser
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** `text.contrast.low`: a text layer on a texture too close to its colour. */
class TextContrastValidatorTest {

    private val light = png(0xFFC6C6C6.toInt())
    private val dark = png(0xFF3B4252.toInt())

    private fun png(argb: Int, size: Int = 8): ByteArray {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until size) for (x in 0 until size) image.setRGB(x, y, argb)
        return ByteArrayOutputStream().also { ImageIO.write(image, "PNG", it) }.toByteArray()
    }

    private fun check(
        layersJson: String,
        textures: Map<String, ByteArray> = mapOf("btc:light" to light, "btc:dark" to dark),
        style: ButtonTextStyle = ButtonTextStyle(),
        loader: ((String) -> ByteArray?)? = { textures[it] },
    ): List<MenuValidationService.Issue> {
        val entry = JsonParser.parseString("""{"_visual_layers":$layersJson}""").asJsonObject
        return mutableListOf<MenuValidationService.Issue>().also {
            TextContrastValidator.validate(entry, it, loader, style)
        }
    }

    private fun image(src: String, id: String = "bg", type: String = "image", extra: String = "") =
        """{"id":"$id","type":"$type","name":"$id","x":10,"y":10,"width":60,"height":20,"src":"$src"$extra}"""

    private fun text(id: String = "label", extra: String = "") =
        """{"id":"$id","type":"text","name":"Label","x":14,"y":16,"width":50,"height":8,"text":"Open"$extra}"""

    @Test
    fun `a default white text on a light image is a warning on the text layer`() {
        val found = check("[${image("btc:light")},${text()}]")

        assertEquals(1, found.size)
        val issue = found.single()
        assertEquals(MenuValidationService.Severity.WARNING, issue.severity)
        assertEquals("text.contrast.low", issue.code)
        assertEquals("label", issue.editorId)
        assertEquals("_visual_layers[1]", issue.path)
        assertTrue("1.7" in issue.message && "4.50:1" in issue.message, issue.message)
    }

    @Test
    fun `a white text on a dark nine-patch is fine`() {
        assertEquals(emptyList(), check("[${image("btc:dark", type = "ninepatch")},${text()}]"))
    }

    @Test
    fun `a text with its own dark colour on a light image is fine`() {
        assertEquals(emptyList(), check("""[${image("btc:light")},${text(extra = ",\"color\":\"#222222\"")}]"""))
    }

    @Test
    fun `an explicit white text on a light image is as faulty as the default one`() {
        assertEquals(1, check("""[${image("btc:light")},${text(extra = ",\"color\":\"#FFFFFF\"")}]""").size)
    }

    @Test
    fun `the default colour comes from the configuration`() {
        val darkText = ButtonTextStyle(textColor = "#101010")
        assertEquals(emptyList(), check("[${image("btc:light")},${text()}]", style = darkText))
    }

    @Test
    fun `the minimum ratio comes from the configuration`() {
        val lenient = ButtonTextStyle(minContrast = 1.5)
        assertEquals(emptyList(), check("[${image("btc:light")},${text()}]", style = lenient))
    }

    @Test
    fun `a texture that cannot be read gives no finding`() {
        val textures = mapOf("btc:light" to "not a png".toByteArray())
        assertEquals(emptyList(), check("[${image("btc:light")},${text()}]", textures))
    }

    @Test
    fun `a missing texture gives no finding`() {
        assertEquals(emptyList(), check("[${image("btc:gone")},${text()}]"))
    }

    @Test
    fun `a loader that throws gives no finding`() {
        assertEquals(emptyList(), check("[${image("btc:light")},${text()}]", loader = { error("disk") }))
    }

    @Test
    fun `without a texture loader the check is skipped`() {
        assertEquals(emptyList(), check("[${image("btc:light")},${text()}]", loader = null))
    }

    @Test
    fun `an image above the text does not back it`() {
        assertEquals(emptyList(), check("[${text()},${image("btc:light")}]"))
    }

    @Test
    fun `an image that does not reach the text box does not back it`() {
        val far = """{"id":"far","type":"image","x":200,"y":200,"width":20,"height":20,"src":"btc:light"}"""
        assertEquals(emptyList(), check("[$far,${text()}]"))
    }

    @Test
    fun `the image nearest under the text decides, a light one further down does not`() {
        assertEquals(
            emptyList(),
            check("[${image("btc:light", "lower")},${image("btc:dark", "upper", type = "ninepatch")},${text()}]"),
        )
    }

    /** An 8 x 8 texture: a 2 px frame of [argb] around [centre] (a transparent centre by default). */
    private fun framed(argb: Int, centre: Int = 0): ByteArray {
        val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 8) for (x in 0 until 8) {
            val edge = x < 2 || y < 2 || x >= 6 || y >= 6
            image.setRGB(x, y, if (edge) argb else centre)
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "PNG", it) }.toByteArray()
    }

    private val insets = ",\"ninePatchInsets\":{\"top\":2,\"right\":2,\"bottom\":2,\"left\":2}"

    @Test
    fun `a transparent layer over a dark one lets the dark one back the text`() {
        val transparent = png(0x00C6C6C6)
        val textures = mapOf("btc:dark" to dark, "btc:clear" to transparent)
        assertEquals(emptyList(), check("[${image("btc:dark")},${image("btc:clear", "clear")},${text()}]", textures))
    }

    @Test
    fun `a text over transparent layers only reads the container background`() {
        val found = check("[${image("btc:clear")},${text()}]", mapOf("btc:clear" to png(0x00C6C6C6)))
        assertEquals(listOf("label"), found.map { it.editorId })
        assertTrue("1.7" in found.single().message, found.single().message)
    }

    @Test
    fun `a nine-patch with a transparent centre shows the container there`() {
        val textures = mapOf("btc:framed" to framed(0xFF3B4252.toInt()))
        val layer = image("btc:framed", type = "ninepatch", extra = insets)
        assertEquals(emptyList(), check("[$layer,${text(extra = ",\"color\":\"#404040\"")}]", textures))
        assertEquals(1, check("[$layer,${text()}]", textures).size, "the default white text is too close to #C6C6C6")
    }

    @Test
    fun `a nine-patch whose centre is not filled shows the container, not the texture under it`() {
        val textures = mapOf("btc:dark" to dark)
        val unfilled = image("btc:dark", type = "ninepatch", extra = insets + ",\"ninePatchCenterMode\":\"none\"")
        assertEquals(1, check("[$unfilled,${text()}]", textures).size)
        assertEquals(emptyList(), check("[$unfilled,${text(extra = ",\"color\":\"#404040\"")}]", textures))
        val stretched = image("btc:dark", type = "ninepatch", extra = insets + ",\"ninePatchCenterMode\":\"stretch\"")
        assertEquals(emptyList(), check("[$stretched,${text()}]", textures))
    }

    @Test
    fun `a text with colour tags is left alone`() {
        assertEquals(
            emptyList(),
            check("""[${image("btc:light")},{"id":"t","type":"text","x":14,"y":16,"width":50,"height":8,"text":"<gold>Open"}]"""),
        )
    }

    @Test
    fun `a placeholder that starts like a colour name is not a colour tag`() {
        val placeholder = """{"id":"t","type":"text","x":14,"y":16,"width":50,"height":8,"text":"<gold_amount>"}"""
        assertEquals(1, check("[${image("btc:light")},$placeholder]").size)
    }

    @Test
    fun `layers of two different views never overlap`() {
        val other = image("btc:light", extra = ",\"viewId\":\"b\"")
        assertEquals(emptyList(), check("""[$other,${text(extra = ",\"viewId\":\"a\"")}]"""))
    }

    @Test
    fun `an invisible image does not back the text`() {
        assertEquals(emptyList(), check("""[${image("btc:light", extra = ",\"visible\":false")},${text()}]"""))
    }

    @Test
    fun `children of a viewport are placed relative to it`() {
        val viewport = """{"id":"v","type":"viewport","x":100,"y":100,"width":90,"height":54,"children":[
            ${image("btc:light")},${text()}]}"""
        assertEquals(listOf("label"), check("[$viewport]").map { it.editorId })
    }

    @Test
    fun `layers placed by a flex container are skipped`() {
        val container = """{"id":"c","type":"container","x":0,"y":0,"width":90,"height":54,"children":[
            ${image("btc:light")},${text()}]}"""
        assertEquals(emptyList(), check("[$container]"))
    }

    @Test
    fun `a texture id that tries to leave the pack is never requested`() {
        val asked = mutableListOf<String>()
        check("""[${image("../../secret")},${image("/etc/passwd", "b")},${text()}]""", loader = { asked += it; null })
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `an entry without visual layers has nothing to check`() {
        val found = mutableListOf<MenuValidationService.Issue>()
        TextContrastValidator.validate(JsonParser.parseString("{}").asJsonObject, found, { null }, ButtonTextStyle())
        assertEquals(emptyList(), found)
    }

    /** [count] pairs (backdrop `btc:t<i>`, white text over it) stacked far enough apart not to overlap each other. */
    private fun pairs(count: Int, source: (Int) -> String): String = (0 until count).joinToString(",", "[", "]") { i ->
        val top = 40 * i
        """{"id":"bg$i","type":"image","x":10,"y":$top,"width":60,"height":20,"src":"${source(i)}"},""" +
            """{"id":"t$i","type":"text","name":"T$i","x":14,"y":${top + 6},"width":50,"height":8,"text":"Open"}"""
    }

    @Test
    fun `a texture shared by many texts is decoded once`() {
        val asked = mutableListOf<String>()
        val found = check(pairs(5) { "btc:light" }, loader = { asked += it; light })
        assertEquals(5, found.size)
        assertEquals(listOf("btc:light"), asked)
    }

    @Test
    fun `textures beyond the bound of distinct ones are not measured`() {
        val limit = TextContrastValidator.MAX_DISTINCT_TEXTURES
        val asked = mutableListOf<String>()
        val found = check(pairs(limit + 1) { "btc:t$it" }, loader = { asked += it; light })
        assertEquals(limit, asked.size)
        assertEquals(limit, found.size, "the text over the texture past the bound gives no finding")
        assertTrue(found.none { it.editorId == "t$limit" })
    }

    private fun partialFinding() = MenuValidationService.Issue(MenuValidationService.Severity.WARNING, "text.contrast.low", "partial")

    @Test
    fun `an exception in the contrast check gives no finding and does not fail the validation`() {
        val issues = mutableListOf(partialFinding())
        MenuValidationService.validateTextContrast(JsonParser.parseString("{}").asJsonObject, issues) { _, found ->
            found += partialFinding()
            throw IllegalStateException("boom")
        }
        assertEquals(1, issues.size, "only what was there before the check remains")
    }

    @Test
    fun `an Error in the contrast check is rethrown`() {
        assertFailsWith<LinkageError> {
            MenuValidationService.validateTextContrast(JsonParser.parseString("{}").asJsonObject, mutableListOf()) { _, _ ->
                throw LinkageError("boom")
            }
        }
    }
}
