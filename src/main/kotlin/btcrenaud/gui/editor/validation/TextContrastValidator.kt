package btcrenaud.gui.editor.validation

import btcrenaud.gui.ButtonTextStyle
import btcrenaud.gui.editor.assets.GuiAssetStorageService
import btcrenaud.gui.editor.assets.NinePatchAssetGenerator
import btcrenaud.gui.editor.validation.MenuValidationService.Issue
import btcrenaud.gui.editor.validation.MenuValidationService.Severity
import btcrenaud.gui.viewport.SafeImages
import btcrenaud.gui.viewport.ViewportLimits
import btcrenaud.gui.parseTextColor
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.awt.image.BufferedImage
import net.kyori.adventure.text.format.NamedTextColor
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Warns (`text.contrast.low`) when a text layer is hard to read on the image or nine-patch drawn under it.
 *
 * Only a warning, and only when everything can be measured: a texture that cannot be found or decoded, a text with
 * its own colour tags or a layer whose position the flex layout decides gives no finding rather than a guess.
 *
 * Known limits: positions are read from the saved x/y (layers inside a `container` are placed by the browser's
 * flexbox, so they are skipped); the text box stands for the glyphs; the nearest backdrop under the text decides, it is
 * not blended with the ones below it, except that a layer which paints nothing under the text lets the one below show
 * through. The backdrop is what the player sees: each pixel is composed over the container background
 * ([TextContrast.CONTAINER_BACKGROUND]), so a transparent pixel is the container; a nine-patch is read where the text
 * sits in its source, and the part it leaves unfilled (`ninePatchCenterMode` none, or fill off) is the container.
 */
internal object TextContrastValidator {

    const val CODE = "text.contrast.low"

    /** Technical guard: layers read per menu, so a hostile page cannot make the pairwise scan quadratic on thousands of layers. */
    private const val MAX_LAYERS = 512

    /** Distinct textures decoded per validation; a text over any further texture gives no finding. */
    const val MAX_DISTINCT_TEXTURES = 32

    private val LOGGER = java.util.logging.Logger.getLogger(TextContrastValidator::class.java.name)

    private val INLINE_COLOR = Regex(
        "<\\s*(?:#|(?:color|colour|c|gradient|rainbow|transition)\\s*[>:]|(?:${NamedTextColor.NAMES.keys().joinToString("|")})\\s*[>:])",
        RegexOption.IGNORE_CASE,
    )

    /**
     * @param textureOf bytes of a texture by asset id; null (no registry yet) skips the whole check.
     */
    fun validate(
        entry: JsonObject,
        issues: MutableList<Issue>,
        textureOf: ((String) -> ByteArray?)?,
        style: ButtonTextStyle,
    ) {
        if (textureOf == null) return
        val layers = entry.get("_visual_layers")?.takeIf { it.isJsonArray }?.asJsonArray ?: return
        val placed = mutableListOf<Placed>()
        collect(layers, "_visual_layers", Origin.ROOT, null, placed)

        val minimum = style.minContrastRatio()
        val textColorFallback = style.textRgb()
        val backdrops = Backdrops(textureOf)
        try {
            placed.forEachIndexed { index, text ->
                if (text.type != "text") return@forEachIndexed
                val color = effectiveColor(text.layer, textColorFallback) ?: return@forEachIndexed
                val ratio = ratioUnder(text, placed.subList(0, index), color, backdrops) ?: return@forEachIndexed
                if (ratio >= minimum) return@forEachIndexed
                val name = text.layer.string("name") ?: "text"
                issues += Issue(
                    Severity.WARNING, CODE,
                    "Text layer '$name' has a contrast ratio of ${"%.2f".format(Locale.ROOT, ratio)}:1 against the texture under it " +
                        "(text colour ${"#%06X".format(Locale.ROOT, color)}), below the ${"%.2f".format(Locale.ROOT, minimum)}:1 minimum. " +
                        "Change the text colour or the texture, or lower the minimum in the GUI configuration.",
                    editorId = text.layer.string("id"), path = text.path,
                )
            }
        } finally {
            backdrops.clear()
        }
    }

    /**
     * Ratio against what the player sees under [text]: the nearest layer below that paints it, or the container
     * background when the layers below it paint nothing there. Null when no measurable layer lies under the text.
     */
    private fun ratioUnder(text: Placed, below: List<Placed>, textColor: Int, backdrops: Backdrops): Double? {
        var unpainted = false
        for (candidate in below.asReversed()) {
            if (candidate.type != "image" && candidate.type != "ninepatch") continue
            if (!sameScreen(candidate.view, text.view)) continue
            val overlap = text.overlap(candidate) ?: continue
            val source = candidate.layer.string("src")?.takeIf(::plausibleTextureId) ?: continue
            val backdrop = backdrops.measure(source, candidate, overlap) ?: continue
            if (backdrop.coverage == 0.0) {
                unpainted = true
                continue
            }
            return TextContrast.ratio(TextContrast.relativeLuminance(textColor), backdrop.luminance)
        }
        if (!unpainted) return null
        return TextContrast.ratio(TextContrast.relativeLuminance(textColor), TextContrast.relativeLuminance(TextContrast.CONTAINER_BACKGROUND))
    }

    /**
     * Decoded textures and measured regions of one validation. Both are cached (many texts over the same
     * button texture), the number of distinct textures is bounded, and [clear] frees them at the end.
     */
    private class Backdrops(private val textureOf: (String) -> ByteArray?) {
        private val images = HashMap<String, BufferedImage?>()
        private val measured = HashMap<Region, TextContrast.Backdrop?>()
        private var capReported = false

        /** What the player sees of the texture [source] of [layer] under [overlap]; null when it cannot be measured. */
        fun measure(source: String, layer: Placed, overlap: DoubleArray): TextContrast.Backdrop? {
            val image = image(source) ?: return null
            val (box, hole) = layer.sourceOf(overlap, image)
            return measured.getOrPut(Region(source, box.toList(), hole?.toList())) {
                TextContrast.averageLuminance(image, box[0], box[1], box[2], box[3], hole = hole)
            }
        }

        private fun image(source: String): BufferedImage? {
            if (images.containsKey(source)) return images[source]
            if (images.size >= MAX_DISTINCT_TEXTURES) {
                if (!capReported) {
                    capReported = true
                    LOGGER.fine("Text contrast: more than $MAX_DISTINCT_TEXTURES distinct textures in one menu, the others are not measured.")
                }
                return null
            }
            return decode(source, textureOf).also { images[source] = it }
        }

        fun clear() {
            images.clear()
            measured.clear()
        }
    }

    /** A measured part of a texture: the region read and the part of it left unfilled (null when all of it is drawn). */
    private data class Region(val source: String, val box: List<Int>, val hole: List<Int>?)

    /** Colour the text is drawn in, or null when it carries its own colour tags or an unreadable colour. */
    private fun effectiveColor(layer: JsonObject, fallback: Int): Int? {
        val text = layer.string("text")?.takeIf { it.isNotBlank() } ?: return null
        if (INLINE_COLOR.containsMatchIn(text)) return null
        val explicit = layer.string("color")?.takeIf { it.isNotBlank() } ?: return fallback
        return parseTextColor(explicit)
    }

    /** A view's own layers never show together; a layer without a view is common to all of them. */
    private fun sameScreen(first: String?, second: String?): Boolean = first == null || second == null || first == second

    /** Guard before the id reaches the pack providers, which resolve it against their own storage. */
    private fun plausibleTextureId(id: String): Boolean =
        id.length <= 256 && !id.contains("..") && !id.startsWith("/") && id.none { it == '\\' || it.isISOControl() }

    private fun decode(id: String, textureOf: (String) -> ByteArray?): BufferedImage? {
        val bytes = runCatching { textureOf(id) }.getOrNull() ?: return null
        if (bytes.size > GuiAssetStorageService.MAX_ASSET_SIZE_BYTES) return null
        return SafeImages.read(bytes, ViewportLimits.MAX_SOURCE_SIDE)
    }

    /** Visible layers in paint order, with the position of each on the menu; flex-placed subtrees are left out. */
    private fun collect(array: JsonArray, prefix: String, origin: Origin, view: String?, out: MutableList<Placed>) {
        array.forEachIndexed { index, element ->
            if (out.size >= MAX_LAYERS) return
            val layer = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEachIndexed
            if (layer.get("visible")?.takeIf { it.isJsonPrimitive }?.asBoolean == false) return@forEachIndexed
            val path = "$prefix[$index]"
            val type = layer.string("type") ?: return@forEachIndexed
            val x = origin.x + (layer.number("x") ?: 0.0)
            val y = origin.y + (layer.number("y") ?: 0.0)
            val screen = view ?: layer.string("viewId")
            out += Placed(layer, path, type, screen, x, y, layer.number("width") ?: 0.0, layer.number("height") ?: 0.0)
            if (type == "container") return@forEachIndexed
            layer.get("children")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.let { collect(it, "$path/children", Origin(x, y), screen, out) }
        }
    }

    private class Origin(val x: Double, val y: Double) {
        companion object {
            val ROOT = Origin(0.0, 0.0)
        }
    }

    private class Placed(
        val layer: JsonObject,
        val path: String,
        val type: String,
        val view: String?,
        val x: Double,
        val y: Double,
        val width: Double,
        val height: Double,
    ) {
        /** The part of [other] this layer covers as (x, y, right, bottom), or null when they do not meet. */
        fun overlap(other: Placed): DoubleArray? {
            if (width <= 0 || height <= 0 || other.width <= 0 || other.height <= 0) return null
            val left = maxOf(x, other.x)
            val top = maxOf(y, other.y)
            val right = minOf(x + width, other.x + other.width)
            val bottom = minOf(y + height, other.y + other.height)
            return if (right > left && bottom > top) doubleArrayOf(left, top, right, bottom) else null
        }

        /** [overlap] mapped onto the pixels of [image] drawn stretched over this layer, at least one pixel wide and high. */
        fun pixelsOf(overlap: DoubleArray, image: BufferedImage): IntArray {
            val x0 = floor((overlap[0] - x) / width * image.width).toInt()
            val y0 = floor((overlap[1] - y) / height * image.height).toInt()
            val x1 = maxOf(ceil((overlap[2] - x) / width * image.width).toInt(), x0 + 1)
            val y1 = maxOf(ceil((overlap[3] - y) / height * image.height).toInt(), y0 + 1)
            return intArrayOf(x0, y0, x1, y1)
        }

        /**
         * The part of the texture of this layer that [overlap] shows, as (x0, y0, x1, y1), and the part a nine-patch leaves
         * unfilled (same coordinates) or null. An image is read by [pixelsOf]. A nine-patch is read through its margins,
         * the way [NinePatchAssetGenerator] draws it: corners keep their size, edges and centre are stretched. A
         * nine-patch whose margins do not fit its size or its source is read whole, with no hole.
         */
        fun sourceOf(overlap: DoubleArray, image: BufferedImage): Pair<IntArray, IntArray?> {
            if (type != "ninepatch") return pixelsOf(overlap, image) to null
            val insets = NinePatchAssetGenerator.Insets.from(layer.get("ninePatchInsets")?.takeIf { it.isJsonObject }?.asJsonObject)
            if (insets.left + insets.right > width || insets.top + insets.bottom > height ||
                insets.left + insets.right > image.width || insets.top + insets.bottom > image.height
            ) return intArrayOf(0, 0, image.width, image.height) to null
            val x0 = floor(sourceAxis(overlap[0] - x, width, insets.left, insets.right, image.width)).toInt().coerceIn(0, image.width - 1)
            val y0 = floor(sourceAxis(overlap[1] - y, height, insets.top, insets.bottom, image.height)).toInt().coerceIn(0, image.height - 1)
            val x1 = maxOf(ceil(sourceAxis(overlap[2] - x, width, insets.left, insets.right, image.width)).toInt(), x0 + 1).coerceAtMost(image.width)
            val y1 = maxOf(ceil(sourceAxis(overlap[3] - y, height, insets.top, insets.bottom, image.height)).toInt(), y0 + 1).coerceAtMost(image.height)
            // The centre is drawn only when it is filled and its mode is not none (NinePatchAssetGenerator.compose).
            val fill = layer.get("ninePatchFill")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean != false
            val centreDrawn = fill && (layer.string("ninePatchCenterMode") ?: "stretch") != "none"
            val hole = if (centreDrawn) null else intArrayOf(insets.left, insets.top, image.width - insets.right, image.height - insets.bottom)
            return intArrayOf(x0, y0, x1, y1) to hole
        }

        /** Position [local] (on a layer side of [size] px, margins [low] and [high]) mapped onto a source side of [source] px. */
        private fun sourceAxis(local: Double, size: Double, low: Int, high: Int, source: Int): Double = when {
            local <= low -> local
            local >= size - high -> source - (size - local)
            else -> low + (local - low) * (source - low - high) / (size - low - high)
        }
    }

    private fun JsonObject.string(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.number(name: String): Double? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
}
