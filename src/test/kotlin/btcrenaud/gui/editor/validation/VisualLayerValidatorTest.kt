package btcrenaud.gui.editor.validation

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class VisualLayerValidatorTest {

    private fun codes(vararg layers: JsonObject): List<String> {
        val entry = JsonObject().apply {
            add("_visual_layers", JsonArray().apply { layers.forEach { add(it) } })
        }
        val issues = mutableListOf<MenuValidationService.Issue>()
        VisualLayerValidator.validate(entry, issues)
        return issues.map { it.code }
    }

    private fun ninePatch(width: Int = 32, height: Int = 32, src: String? = "gui/panel.png") = JsonObject().apply {
        addProperty("type", "ninepatch")
        addProperty("width", width)
        addProperty("height", height)
        src?.let { addProperty("src", it) }
    }

    @Test
    fun `an unknown visual layer type is refused`() {
        assertEquals(listOf("visual.layer.type.unknown"), codes(JsonObject().apply { addProperty("type", "hologram") }))
    }

    @Test
    fun `an unreadable visual layer is refused`() {
        val entry = JsonObject().apply { add("_visual_layers", JsonArray().apply { add(7) }) }
        val issues = mutableListOf<MenuValidationService.Issue>()
        VisualLayerValidator.validate(entry, issues)
        assertEquals(listOf("visual.layer.malformed"), issues.map { it.code })
    }

    @Test
    fun `a nine-patch narrower than its margins is refused`() {
        assertEquals(listOf("visual.ninepatch.width.too_small"), codes(ninePatch(width = 6)))
    }

    @Test
    fun `a nine-patch without a source texture is refused`() {
        assertEquals(listOf("visual.ninepatch.source.missing"), codes(ninePatch(src = null)))
    }

    @Test
    fun `a complete nine-patch is accepted`() {
        assertEquals(emptyList(), codes(ninePatch()))
    }

    @Test
    fun `F11 - a nine-patch over the size bound is refused, at the bound it is accepted`() {
        assertEquals(listOf("visual.ninepatch.size.too_large"), codes(ninePatch(width = 1025)))
        assertEquals(listOf("visual.ninepatch.size.too_large"), codes(ninePatch(height = 5000)))
        assertEquals(emptyList(), codes(ninePatch(width = 1024, height = 1024)))
    }

    @Test
    fun `a nine-patch of size zero is refused`() {
        assertEquals(
            listOf("visual.ninepatch.width.invalid", "visual.ninepatch.width.too_small"),
            codes(ninePatch(width = 0)),
        )
        assertEquals(
            listOf("visual.ninepatch.height.invalid", "visual.ninepatch.height.too_small"),
            codes(ninePatch(height = 0)),
        )
    }

    @Test
    fun `margins that are not an object are refused, null included`() {
        for (notAnObject in listOf(JsonArray(), JsonNull.INSTANCE, JsonPrimitive(4), JsonPrimitive("4"))) {
            assertEquals(
                listOf("visual.ninepatch.insets.invalid"),
                codes(ninePatch().apply { add("ninePatchInsets", notAnObject) }),
                notAnObject.toString(),
            )
        }
        assertEquals(emptyList(), codes(ninePatch().apply { add("ninePatchInsets", JsonObject()) }))
    }

    @Test
    fun `a mode that is not a text is refused, null included`() {
        for (key in listOf("ninePatchEdgeMode", "ninePatchCenterMode")) {
            for (notText in listOf(JsonNull.INSTANCE, JsonPrimitive(1), JsonArray(), JsonObject())) {
                assertEquals(
                    listOf("visual.ninepatch.mode.invalid"),
                    codes(ninePatch().apply { add(key, notText) }),
                    "$key $notText",
                )
            }
            assertEquals(emptyList(), codes(ninePatch().apply { addProperty(key, "repeat") }))
        }
    }

    @Test
    fun `a nested layer is checked like its parent`() {
        val parent = JsonObject().apply {
            addProperty("type", "container")
            add("children", JsonArray().apply { add(JsonObject().apply { addProperty("type", "hologram") }) })
        }
        assertEquals(listOf("visual.layer.type.unknown"), codes(parent))
    }
}
