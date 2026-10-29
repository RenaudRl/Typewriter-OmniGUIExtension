package btcrenaud.gui.editor.validation

import btcrenaud.gui.editor.validation.MenuValidationService.Issue
import btcrenaud.gui.editor.validation.MenuValidationService.Severity
import btcrenaud.gui.viewport.ViewportLimits
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Validates decorative layers (`_visual_layers`) before a save can replace the staged entry. */
internal object VisualLayerValidator {

    private val SUPPORTED_TYPES =
        setOf("image", "text", "container", "viewport", "tilemap", "ninepatch", "slot")

    /** Margin of a nine-patch that sets none (same as the generator and the web editor). */
    private const val DEFAULT_INSET = 4.0

    fun validate(entry: JsonObject, issues: MutableList<Issue>) {
        val layers = entry.get("_visual_layers")?.takeIf { it.isJsonArray }?.asJsonArray ?: return
        walk(layers, "_visual_layers", issues)
    }

    private fun walk(array: JsonArray, prefix: String, issues: MutableList<Issue>) {
        array.forEachIndexed { index, element ->
            val path = "$prefix[$index]"
            val layer = element.takeIf { it.isJsonObject }?.asJsonObject
            if (layer == null) {
                issues += Issue(Severity.ERROR, "visual.layer.malformed", "Unreadable visual layer.", path = path)
                return@forEachIndexed
            }
            val type = layer.get("type")?.takeIf { it.isJsonPrimitive }?.asString
            if (type == null || type !in SUPPORTED_TYPES) {
                issues += Issue(
                    Severity.ERROR,
                    "visual.layer.type.unknown",
                    "Unknown visual layer type: '${type ?: "missing"}'.",
                    path = "$path/type",
                )
            }
            if (type == "ninepatch") validateNinePatch(layer, path, issues)
            layer.get("children")?.takeIf { it.isJsonArray }?.asJsonArray?.let { walk(it, "$path/children", issues) }
        }
    }

    private fun validateNinePatch(layer: JsonObject, path: String, issues: MutableList<Issue>) {
        val width = layer.number("width")
        val height = layer.number("height")
        if (width == null || width <= 0) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.width.invalid", "The width of a nine-patch must be positive.", path = "$path/width")
        }
        if (height == null || height <= 0) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.height.invalid", "The height of a nine-patch must be positive.", path = "$path/height")
        }
        val maxSide = ViewportLimits.MAX_SOURCE_SIDE
        if ((width ?: 0.0) > maxSide || (height ?: 0.0) > maxSide) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.size.too_large", "A nine-patch cannot exceed $maxSide x $maxSide pixels.", path = path)
        }
        val source = layer.get("src")?.takeIf { it.isJsonPrimitive }?.asString
            ?: layer.get("unicode")?.takeIf { it.isJsonPrimitive }?.asString
        if (source.isNullOrBlank()) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.source.missing", "A nine-patch needs a source texture.", path = "$path/src")
        }
        // Present but mistyped (a JsonNull, an array, a number) is refused, not read as absent.
        val rawInsets = layer.get("ninePatchInsets")
        if (rawInsets != null && !rawInsets.isJsonObject) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.insets.invalid", "The margins of a nine-patch must be an object.", path = "$path/ninePatchInsets")
        }
        for (modeKey in listOf("ninePatchEdgeMode", "ninePatchCenterMode")) {
            val mode = layer.get(modeKey)
            if (mode != null && !(mode.isJsonPrimitive && mode.asJsonPrimitive.isString)) {
                issues += Issue(Severity.ERROR, "visual.ninepatch.mode.invalid", "$modeKey must be a text.", path = "$path/$modeKey")
            }
        }
        val insets = rawInsets?.takeIf { it.isJsonObject }?.asJsonObject
        val top = insets?.number("top") ?: DEFAULT_INSET
        val right = insets?.number("right") ?: DEFAULT_INSET
        val bottom = insets?.number("bottom") ?: DEFAULT_INSET
        val left = insets?.number("left") ?: DEFAULT_INSET
        if (listOf(top, right, bottom, left).any { it < 0 }) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.insets.negative", "The margins of a nine-patch cannot be negative.", path = "$path/ninePatchInsets")
        }
        if (width != null && left + right > width) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.width.too_small", "The width of the nine-patch is smaller than its left + right margins.", path = "$path/width")
        }
        if (height != null && top + bottom > height) {
            issues += Issue(Severity.ERROR, "visual.ninepatch.height.too_small", "The height of the nine-patch is smaller than its top + bottom margins.", path = "$path/height")
        }
    }

    private fun JsonObject.number(name: String): Double? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
}
