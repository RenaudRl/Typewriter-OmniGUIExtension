package btcrenaud.gui.editor.assets

import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.viewport.SafeImages
import btcrenaud.gui.viewport.ViewportLimits
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.engine.paper.logger
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Materializes the web editor's nine-patch layers into bitmap glyph textures.
 * Minecraft bitmap providers cannot crop a source image per glyph, therefore
 * the nine cells are composed once into a derived image before the pack is
 * written. The identity algorithm mirrors gui-editor-web/model/ninePatch.ts.
 *
 * Size bound (F11): a layer larger than [ViewportLimits.MAX_SOURCE_SIDE] is refused, and so is a
 * source texture larger than that. [btcrenaud.gui.editor.validation.VisualLayerValidator] applies the
 * same bound when the page is saved, so the generator is only the second line of defence.
 */
object NinePatchAssetGenerator {

    /** Where the Typewriter pages live: the generator only reads them, the caller may point elsewhere. */
    val DEFAULT_PAGES_DIR: Path = Path.of("plugins/Typewriter/pages")

    /** Margin of a nine-patch that sets none: the same value as the web editor. */
    internal const val DEFAULT_INSET = 4

    /**
     * Writes `ninepatch/<key>.png` under [assetsDir] for every `ninepatch` layer of the entries of the
     * pages in [pagesDir] (their `_visual_layers`), and removes the bitmaps no layer asks for any more
     * (they would ship in the pack as dead textures). Returns how many textures were written.
     *
     * Nothing is removed when a page could not be read: its layers are unknown, so is what is orphaned.
     */
    fun generate(
        assetsDir: Path,
        registry: ResourcePackRegistry,
        pagesDir: Path = DEFAULT_PAGES_DIR,
        warn: (String) -> Unit = { logger.warning(it) },
    ): Int {
        val outputDir = assetsDir.resolve("ninepatch")
        Files.createDirectories(outputDir)
        var generated = 0
        val wanted = HashSet<String>()
        var pagesKnown = true

        if (Files.isDirectory(pagesDir)) {
            runCatching {
                Files.list(pagesDir).use { stream ->
                    stream.filter { it.fileName.toString().endsWith(".json") }.forEach { pageFile ->
                        // One page at a time: a faulty page is reported and skipped, the others are still generated.
                        runCatching { generated += generatePage(pageFile, outputDir, registry, wanted, warn) }
                            .onFailure {
                                if (it is Error) throw it
                                pagesKnown = false
                                warn("[GUI-Editor] Nine-patch generation skipped page ${pageFile.fileName}: $it")
                            }
                    }
                }
            }.onFailure {
                // OOM and linkage errors are not page faults: let them reach the caller.
                if (it is Error) throw it
                pagesKnown = false
                warn("[GUI-Editor] Nine-patch generation failed: ${it.message}")
            }
        }
        if (pagesKnown) removeOrphans(outputDir, wanted, warn)
        return generated
    }

    /** The derived bitmaps of [outputDir] that are not in [wanted] (file names); other files are not ours and stay. */
    private fun removeOrphans(outputDir: Path, wanted: Set<String>, warn: (String) -> Unit) {
        runCatching {
            Files.list(outputDir).use { stream ->
                stream.filter { Files.isRegularFile(it) && DERIVED_NAME.matches(it.fileName.toString()) && it.fileName.toString() !in wanted }
                    .toList()
            }.forEach(Files::delete)
        }.onFailure {
            if (it is Error) throw it
            warn("[GUI-Editor] Could not remove the unused nine-patch bitmaps: ${it.message}")
        }
    }

    /** Name of a derived bitmap: the 8 hexadecimal digits of [key] and `.png`. */
    private val DERIVED_NAME = Regex("[0-9a-f]{8}\\.png")

    private fun generatePage(
        pageFile: Path,
        outputDir: Path,
        registry: ResourcePackRegistry,
        wanted: MutableSet<String>,
        warn: (String) -> Unit,
    ): Int {
        val page = Files.newBufferedReader(pageFile, StandardCharsets.UTF_8).use { JsonParser.parseReader(it) }
            .takeIf { it.isJsonObject }?.asJsonObject ?: return 0
        val entries = page.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray ?: return 0
        var generated = 0
        entries.filterIsInstance<JsonObject>().forEach { entry ->
            val entryId = entry.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: "?"
            val layers = entry.get("_visual_layers")?.takeIf { it.isJsonArray }?.asJsonArray ?: return@forEach
            walkLayers(layers) { layer ->
                // Wanted even if this run cannot draw it: a bitmap kept from an earlier run beats none.
                wanted += "${key(layer)}.png"
                val written = runCatching { generateLayer(layer, entryId, outputDir, registry, warn) }
                    .onFailure {
                        if (it is Error) throw it
                        warn("[GUI-Editor] Nine-patch skipped in entry $entryId: $it")
                    }
                    .getOrDefault(false)
                if (written) generated++
            }
        }
        return generated
    }

    private fun generateLayer(
        layer: JsonObject,
        entryId: String,
        outputDir: Path,
        registry: ResourcePackRegistry,
        warn: (String) -> Unit,
    ): Boolean {
        val sourceId = layer.text("src")
            ?: layer.text("unicode")?.let { unicode ->
                registry.getAllAssets().firstOrNull { it.unicode == unicode }?.id
            }
        if (sourceId == null) {
            warn("[GUI-Editor] Nine-patch without a source asset in entry $entryId.")
            return false
        }
        val width = layer.int("width", 1)
        val height = layer.int("height", 1)
        val insets = Insets.from(layer.insetsObject())
        val maxSide = ViewportLimits.MAX_SOURCE_SIDE
        if (width < 1 || height < 1) {
            warn("[GUI-Editor] Nine-patch invalid: ${width}x$height is not a positive size in entry $entryId.")
            return false
        }
        if (width > maxSide || height > maxSide) {
            warn("[GUI-Editor] Nine-patch too large: ${width}x$height > $maxSide in entry $entryId.")
            return false
        }
        if (width < insets.left + insets.right || height < insets.top + insets.bottom) {
            warn("[GUI-Editor] Nine-patch invalid: ${width}x$height < margins ${insets.left + insets.right}x${insets.top + insets.bottom} in entry $entryId.")
            return false
        }
        val sourceBytes = registry.getGlyphTexture(sourceId)
        if (sourceBytes == null) {
            warn("[GUI-Editor] Source texture not found for nine-patch '$sourceId'.")
            return false
        }
        val source = SafeImages.read(sourceBytes, maxSide)
        if (source == null) {
            warn("[GUI-Editor] Source texture unreadable or larger than $maxSide px for nine-patch '$sourceId'.")
            return false
        }
        val image = compose(
            source,
            width,
            height,
            insets,
            layer.text("ninePatchEdgeMode") ?: "stretch",
            layer.text("ninePatchCenterMode") ?: "stretch",
            layer.fill(),
            warn,
        ) ?: return false
        Files.write(outputDir.resolve("${key(layer)}.png"), png(image))
        return true
    }

    private fun walkLayers(layers: JsonArray, visitor: (JsonObject) -> Unit) {
        layers.filterIsInstance<JsonObject>().forEach { layer ->
            if (layer.text("type") == "ninepatch") visitor(layer)
            layer.get("children")?.takeIf { it.isJsonArray }?.asJsonArray?.let { walkLayers(it, visitor) }
        }
    }

    /** The nine cells composed into a [width] x [height] image, or null when the margins exceed [source]. */
    internal fun compose(
        source: BufferedImage,
        width: Int,
        height: Int,
        insets: Insets,
        edgeMode: String,
        centerMode: String,
        fillCenter: Boolean,
        warn: (String) -> Unit = { logger.warning(it) },
    ): BufferedImage? {
        if (insets.left + insets.right > source.width || insets.top + insets.bottom > source.height) {
            warn("[GUI-Editor] Nine-patch: the margins exceed the size of the source texture.")
            return null
        }
        val result = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val graphics = result.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
        graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED)

        val sourceCenterWidth = source.width - insets.left - insets.right
        val sourceCenterHeight = source.height - insets.top - insets.bottom
        val targetCenterWidth = width - insets.left - insets.right
        val targetCenterHeight = height - insets.top - insets.bottom

        drawFit(graphics, source, 0, 0, insets.left, insets.top, 0, 0, insets.left, insets.top, "stretch")
        drawFit(graphics, source, source.width - insets.right, 0, insets.right, insets.top, width - insets.right, 0, insets.right, insets.top, "stretch")
        drawFit(graphics, source, 0, source.height - insets.bottom, insets.left, insets.bottom, 0, height - insets.bottom, insets.left, insets.bottom, "stretch")
        drawFit(graphics, source, source.width - insets.right, source.height - insets.bottom, insets.right, insets.bottom, width - insets.right, height - insets.bottom, insets.right, insets.bottom, "stretch")

        drawFit(graphics, source, insets.left, 0, sourceCenterWidth, insets.top, insets.left, 0, targetCenterWidth, insets.top, edgeMode)
        drawFit(graphics, source, insets.left, source.height - insets.bottom, sourceCenterWidth, insets.bottom, insets.left, height - insets.bottom, targetCenterWidth, insets.bottom, edgeMode)
        drawFit(graphics, source, 0, insets.top, insets.left, sourceCenterHeight, 0, insets.top, insets.left, targetCenterHeight, edgeMode)
        drawFit(graphics, source, source.width - insets.right, insets.top, insets.right, sourceCenterHeight, width - insets.right, insets.top, insets.right, targetCenterHeight, edgeMode)

        if (fillCenter && centerMode != "none") {
            drawFit(graphics, source, insets.left, insets.top, sourceCenterWidth, sourceCenterHeight, insets.left, insets.top, targetCenterWidth, targetCenterHeight, centerMode)
        }
        graphics.dispose()
        return result
    }

    private fun drawFit(
        graphics: Graphics2D,
        source: BufferedImage,
        sourceX: Int,
        sourceY: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        targetX: Int,
        targetY: Int,
        targetWidth: Int,
        targetHeight: Int,
        mode: String,
    ) {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return
        when (mode) {
            "repeat" -> {
                val oldClip = graphics.clip
                graphics.clip = Rectangle(targetX, targetY, targetWidth, targetHeight)
                var y = targetY
                while (y < targetY + targetHeight) {
                    var x = targetX
                    while (x < targetX + targetWidth) {
                        graphics.drawImage(source, x, y, x + sourceWidth, y + sourceHeight, sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight, null)
                        x += sourceWidth
                    }
                    y += sourceHeight
                }
                graphics.clip = oldClip
            }
            "round" -> {
                val columns = max(1, (targetWidth.toDouble() / sourceWidth).roundToInt())
                val rows = max(1, (targetHeight.toDouble() / sourceHeight).roundToInt())
                val tileWidth = targetWidth.toDouble() / columns
                val tileHeight = targetHeight.toDouble() / rows
                for (row in 0 until rows) for (column in 0 until columns) {
                    val x1 = targetX + (column * tileWidth).roundToInt()
                    val x2 = targetX + ((column + 1) * tileWidth).roundToInt()
                    val y1 = targetY + (row * tileHeight).roundToInt()
                    val y2 = targetY + ((row + 1) * tileHeight).roundToInt()
                    graphics.drawImage(source, x1, y1, x2, y2, sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight, null)
                }
            }
            else -> graphics.drawImage(source, targetX, targetY, targetX + targetWidth, targetY + targetHeight, sourceX, sourceY, sourceX + sourceWidth, sourceY + sourceHeight, null)
        }
    }

    private fun png(image: BufferedImage): ByteArray = ByteArrayOutputStream().use { output ->
        ImageIO.write(image, "PNG", output)
        output.toByteArray()
    }

    /** Texture key; it must reproduce the goldens shared with `ninePatch.test.ts` (F2.6). */
    internal fun key(layer: JsonObject): String {
        val insets = Insets.from(layer.insetsObject())
        val source = layer.text("src") ?: layer.text("unicode").orEmpty()
        val value = listOf(
            source,
            layer.int("width", 1),
            layer.int("height", 1),
            insets.top,
            insets.right,
            insets.bottom,
            insets.left,
            layer.text("ninePatchEdgeMode") ?: "stretch",
            layer.text("ninePatchCenterMode") ?: "stretch",
            if (layer.fill()) "1" else "0",
        ).joinToString("|")
        return "%08x".format(fnv1a(value))
    }

    // The readers below never throw on a mistyped field (a JsonNull, an array where an object is
    // expected): such a field reads as absent, and the save-time validator is what refuses it.
    private fun JsonObject.text(name: String): String? =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.int(name: String, fallback: Int): Int =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt ?: fallback

    private fun JsonObject.insetsObject(): JsonObject? =
        get("ninePatchInsets")?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.fill(): Boolean =
        get("ninePatchFill")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean != false

    internal data class Insets(val top: Int, val right: Int, val bottom: Int, val left: Int) {
        companion object {
            fun from(value: JsonObject?): Insets = Insets(
                top = value?.int("top", DEFAULT_INSET)?.coerceAtLeast(0) ?: DEFAULT_INSET,
                right = value?.int("right", DEFAULT_INSET)?.coerceAtLeast(0) ?: DEFAULT_INSET,
                bottom = value?.int("bottom", DEFAULT_INSET)?.coerceAtLeast(0) ?: DEFAULT_INSET,
                left = value?.int("left", DEFAULT_INSET)?.coerceAtLeast(0) ?: DEFAULT_INSET,
            )
        }
    }

    private fun fnv1a(value: String): Long {
        var hash = 0x811c9dc5L
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            hash = ((hash xor (byte.toInt().toLong() and 0xffL)) * 0x01000193L) and 0xffffffffL
        }
        return hash
    }
}
