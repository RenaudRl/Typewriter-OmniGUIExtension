package btcrenaud.gui.viewport

import btcrenaud.gui.GuiConfigEntry
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.typewritermc.core.entries.Query

/**
 * A scrolling viewport as the web editor compiles it into `_compiled_viewports`: a [width] x
 * [height] window set in the title, showing part of a [contentWidth] x [contentHeight] content
 * (the "world"), shifted by steps of [stepX] / [stepY] pixels.
 *
 * (Not to be confused with `btcrenaud.gui.api.Viewport`, the slot window of a layout: the types of
 * this package are all prefixed, and none is named `Viewport`.)
 *
 * The server pre-bakes one FRAME per position: the image of the window, content shifted and cut.
 * A frame is a glyph of the dedicated font `gui:viewport/<key>`; the title only carries the
 * `<gui_viewport:KEY>` tag and the server picks the frame at render time ([ViewportTitle]).
 * Baking the frames is the pack side (not in this class): [ViewportFrames.replace] receives their
 * result.
 *
 * Every value comes from a page (untrusted data): [parse] bounds each dimension ([ViewportLimits])
 * before any image is allocated.
 */
data class ViewportSpec(
    /** Name of the font and of the files: `[0-9a-f]{8}`, never a path. */
    val key: String,
    /** Target of the `gui:viewport <name> <dx> <dy>` actions; two viewports of the same name scroll together. */
    val name: String,
    val width: Int,
    val height: Int,
    /** Ascent of the frame provider: `title baseline - y` of the window. */
    val ascent: Int,
    val stepX: Int,
    val stepY: Int,
    val contentWidth: Int,
    val contentHeight: Int,
    val items: List<ViewportItem>,
) {
    /** Horizontal positions: 0, step, 2 steps... and the last one flush with the right edge of the content. */
    val columns: Int get() = positions(contentWidth - width, stepX)
    val rows: Int get() = positions(contentHeight - height, stepY)
    val frameCount: Int get() = columns * rows

    /** Pixel offset of the content at column [column], bounded to the content edge. */
    fun offsetX(column: Int): Int = minOf(column * stepX, contentWidth - width)
    fun offsetY(row: Int): Int = minOf(row * stepY, contentHeight - height)

    /** Pixels of all the frames, the budget measure: this is what the client keeps in its atlas. */
    val framePixels: Long get() = width.toLong() * height * frameCount

    companion object {
        /** Entry field holding the compiled viewports (written by the web editor, read by the pack side). */
        const val COMPILED_FIELD = "_compiled_viewports"

        private val KEY = Regex("[0-9a-f]{8}")
        private val NAME = Regex("[A-Za-z0-9_.-]{1,64}")
        private val ASSET_ID = Regex("[a-z0-9_.:/-]{1,128}")

        private fun positions(travel: Int, step: Int): Int =
            if (travel <= 0) 1 else (travel + step - 1) / step + 1

        /** The specification read from [json], or the reason it was refused (for the author). */
        fun parse(json: JsonElement): Parsed {
            val obj = json as? JsonObject ?: return Parsed.Refused("unreadable viewport")
            val key = obj.string("key")?.takeIf(KEY::matches) ?: return Parsed.Refused("key missing or invalid (8 hexadecimal digits)")
            val name = obj.string("name")?.takeIf(NAME::matches) ?: return Parsed.Refused("name missing or invalid (letters, digits, _ . -)")
            val limits = ViewportLimits
            val width = obj.int("width") ?: return Parsed.Refused("width missing")
            val height = obj.int("height") ?: return Parsed.Refused("height missing")
            if (width !in 1..limits.MAX_SIDE || height !in 1..limits.MAX_SIDE) {
                return Parsed.Refused("window ${width}x$height outside 1..${limits.MAX_SIDE} (largest glyph size for the client)")
            }
            val ascent = obj.int("ascent") ?: return Parsed.Refused("ascent missing")
            if (ascent > height) {
                return Parsed.Refused("ascent $ascent greater than height $height: the client would drop the font — lower the bottom of the viewport below the title baseline")
            }
            if (ascent < -limits.MAX_CONTENT_SIDE) return Parsed.Refused("ascent $ascent too low")
            val contentWidth = obj.int("contentWidth") ?: width
            val contentHeight = obj.int("contentHeight") ?: height
            if (contentWidth !in width..limits.MAX_CONTENT_SIDE || contentHeight !in height..limits.MAX_CONTENT_SIDE) {
                return Parsed.Refused("content ${contentWidth}x$contentHeight: must cover the window and stay under ${limits.MAX_CONTENT_SIDE} px")
            }
            val stepX = obj.int("stepX") ?: DEFAULT_STEP
            val stepY = obj.int("stepY") ?: DEFAULT_STEP
            if (stepX !in 1..limits.MAX_SIDE || stepY !in 1..limits.MAX_SIDE) {
                return Parsed.Refused("step ${stepX}x$stepY outside 1..${limits.MAX_SIDE}")
            }
            val rawItems = obj.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return Parsed.Refused("no item")
            if (rawItems.size() > limits.MAX_ITEMS) return Parsed.Refused("${rawItems.size()} items, maximum ${limits.MAX_ITEMS}")
            val items = rawItems.mapIndexed { index, element ->
                item(element) ?: return Parsed.Refused("item $index unreadable (asset or ninepatch, x, y, width, height)")
            }
            val spec = ViewportSpec(key, name, width, height, ascent, stepX, stepY, contentWidth, contentHeight, items)
            val maxFrames = limits.maxFrames
            if (spec.frameCount > maxFrames) {
                return Parsed.Refused("${spec.frameCount} scroll positions, maximum $maxFrames: enlarge the step or reduce the content")
            }
            if (spec.framePixels > limits.MAX_PIXELS_PER_VIEWPORT) {
                return Parsed.Refused("${spec.framePixels} frame pixels, maximum ${limits.MAX_PIXELS_PER_VIEWPORT}: enlarge the step or reduce the window")
            }
            return Parsed.Valid(spec)
        }

        private fun item(element: JsonElement): ViewportItem? {
            val obj = element as? JsonObject ?: return null
            val source = obj.string("asset")?.takeIf { ASSET_ID.matches(it) && !it.contains("..") }?.let(ViewportSource::Asset)
                ?: obj.string("ninepatch")?.takeIf(KEY::matches)?.let(ViewportSource::NinePatch)
                ?: return null
            val x = obj.int("x") ?: return null
            val y = obj.int("y") ?: return null
            val width = obj.int("width") ?: return null
            val height = obj.int("height") ?: return null
            val reach = ViewportLimits.MAX_CONTENT_SIDE
            if (x !in -reach..reach || y !in -reach..reach) return null
            if (width !in 1..ViewportLimits.MAX_SOURCE_SIDE || height !in 1..ViewportLimits.MAX_SOURCE_SIDE) return null
            return ViewportItem(source, x, y, width, height)
        }

        private fun JsonObject.string(name: String): String? =
            get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        /** Exact integers only: `12.5` is refused rather than silently truncated. */
        private fun JsonObject.int(name: String): Int? {
            val primitive = get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asJsonPrimitive ?: return null
            val value = primitive.asDouble
            return if (value % 1.0 == 0.0 && value in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) value.toInt() else null
        }

        /** Step of a chest slot: the value of a viewport that did not set its own. */
        const val DEFAULT_STEP = 18
    }

    sealed interface Parsed {
        data class Valid(val spec: ViewportSpec) : Parsed
        data class Refused(val reason: String) : Parsed
    }
}

/** An image of the world: [source] drawn [width] x [height] at the point ([x], [y]) of the CONTENT. */
data class ViewportItem(val source: ViewportSource, val x: Int, val y: Int, val width: Int, val height: Int)

/** Where an element's image comes from: never a file path read from a page. */
sealed interface ViewportSource {
    /** An asset of the pack registry (`ResourcePackRegistry.getGlyphTexture`). */
    data class Asset(val id: String) : ViewportSource

    /** The bitmap already derived from a ninepatch layer (`NinePatchAssetGenerator`, `ninepatch/<key>.png`). */
    data class NinePatch(val key: String) : ViewportSource
}

/**
 * Safety bounds: they protect generation (memory, CPU) and the client (font atlas) against a
 * hostile or clumsy page.
 *
 * The hard ceilings are constants; the two guard rails an administrator may want to tighten
 * (positions per viewport, pixels of the whole pack) are set in `GuiConfigEntry` and read through
 * [maxFrames] and [maxPixelsTotal].
 *
 * Budget: one frame = one glyph of the viewport's DEDICATED font (U+E000 + index), so no room is
 * taken from the shared E800-EFFF range of the standalone glyphs. What costs is the pixels the
 * client keeps in its font atlas: 4 bytes per pixel.
 */
object ViewportLimits {
    /** Hard ceiling: a glyph wider or taller than 256 does not fit in a client atlas page. */
    const val MAX_SIDE = 256

    /** Hard ceiling: size of the world drawn in the editor, per axis (4096 px); the sheet only carries the window. */
    const val MAX_CONTENT_SIDE = 4096

    /** Hard ceiling: largest side of a source image and of an element (1024 px), against decompression bombs. */
    const val MAX_SOURCE_SIDE = 1024

    /** Hard ceiling: elements per viewport, bounds the composition time of a sheet. */
    const val MAX_ITEMS = 256

    /** Hard ceiling: 128 glyphs (U+E000-E07F) per viewport, which the web editor mirrors. */
    const val FRAMES_CEILING = 128

    /** Hard ceiling: 1 Mpx ~ 4 MB of atlas for one viewport. */
    const val MAX_PIXELS_PER_VIEWPORT = 1L shl 20

    /** Adjustable default: 4 Mpx ~ 16 MB of atlas for the whole pack. */
    const val DEFAULT_MAX_PIXELS_TOTAL = 1 shl 22

    /** Ceiling of that setting: 64 Mpx ~ 256 MB of atlas, beyond it the client has no margin left. */
    const val PIXELS_TOTAL_CEILING = 1 shl 26

    /** Scroll positions allowed to a viewport (`GuiConfigEntry.viewportMaxFrames`), 1..[FRAMES_CEILING]. */
    val maxFrames: Int
        get() = (configured()?.viewportMaxFrames ?: FRAMES_CEILING).coerceIn(1, FRAMES_CEILING)

    /** Frame pixels allowed to the whole pack (`GuiConfigEntry.viewportMaxPixelsTotal`). */
    val maxPixelsTotal: Long
        get() = (configured()?.viewportMaxPixelsTotal ?: DEFAULT_MAX_PIXELS_TOTAL).coerceIn(1, PIXELS_TOTAL_CEILING).toLong()

    // Off a server (tests, generation before the entries load) the read fails: defaults apply.
    private fun configured(): GuiConfigEntry? = runCatching { Query.find<GuiConfigEntry>().firstOrNull() }.getOrNull()
}
