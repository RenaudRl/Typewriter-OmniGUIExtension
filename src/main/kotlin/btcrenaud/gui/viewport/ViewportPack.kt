package btcrenaud.gui.viewport

import btcrenaud.gui.editor.assets.GuiFonts
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.typewritermc.engine.paper.logger
import net.kyori.adventure.key.Key
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * The viewports of the published pages, baked for the pack: one font and one texture per viewport
 * ([ViewportSheet]), plus the frames the title render reads ([ViewportFrames]).
 *
 * Pure with respect to the disk: the sources come through a function and the sheets go out as bytes,
 * so the caller decides where they are written. Meant for a thread that is not a game thread: it
 * decodes and draws images.
 *
 * shortcut: every sheet is recomposed at each pack build, there is no cache of sheets between
 * builds; add one keyed on (specification, source bytes) if bake time ever shows in reload time.
 */
object ViewportPack {

    /** What the pack carries for the viewports, and what the title render needs once the pack is written. */
    data class Built(
        val fonts: Map<Key, JsonArray>,
        /** Zip path to PNG bytes of the sheet. */
        val textures: Map<String, ByteArray>,
        val frames: Map<String, FrameSet>,
    )

    /** The valid viewports of [entry]; each refused specification is reported to [warn]. */
    fun specsOf(entry: JsonObject, warn: (String) -> Unit = { logger.warning(it) }): List<ViewportSpec> {
        val compiled = entry.get(ViewportSpec.COMPILED_FIELD)?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val entryId = entry.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: "?"
        return compiled.mapNotNull { element ->
            when (val parsed = ViewportSpec.parse(element)) {
                is ViewportSpec.Parsed.Valid -> parsed.spec
                is ViewportSpec.Parsed.Refused -> {
                    warn("[GUI] Viewport dropped in '$entryId': ${parsed.reason}")
                    null
                }
            }
        }
    }

    /**
     * Bakes [specs] in the order given (the sorted order of the pages): an exact duplicate is ignored,
     * the same key with another content is dropped, and the total atlas budget
     * ([ViewportLimits.maxPixelsTotal]) drops the viewports that exceed it.
     *
     * A viewport that fails to bake is dropped with a warning and the others are still produced; only
     * an [Error] (out of memory, linkage) propagates.
     */
    fun build(
        specs: List<ViewportSpec>,
        sourceBytes: (ViewportSource) -> ByteArray?,
        warn: (String) -> Unit = { logger.warning(it) },
    ): Built {
        val budget = ViewportLimits.maxPixelsTotal
        val kept = LinkedHashMap<String, ViewportSpec>()
        var pixels = 0L
        for (spec in specs) {
            val existing = kept[spec.key]
            if (existing != null) {
                if (existing != spec) warn("[GUI] Viewport '${spec.key}' dropped: same key as another viewport with a different content.")
                continue
            }
            if (pixels + spec.framePixels > budget) {
                warn("[GUI] Viewport '${spec.key}' (${spec.name}) dropped: the pack would exceed $budget frame pixels (GuiConfigEntry.viewportMaxPixelsTotal).")
                continue
            }
            pixels += spec.framePixels
            kept[spec.key] = spec
        }

        val fonts = LinkedHashMap<Key, JsonArray>()
        val textures = LinkedHashMap<String, ByteArray>()
        val frames = LinkedHashMap<String, FrameSet>()
        for (spec in kept.values) {
            val baked = try {
                bake(spec, sourceBytes, warn)
            } catch (failure: Exception) {
                warn("[GUI] Viewport '${spec.key}' dropped: baking failed (${failure.message}).")
                continue
            }
            fonts[GuiFonts.viewport(spec.key)] = JsonArray().apply { add(ViewportSheet.provider(spec)) }
            textures[ViewportSheet.zipPath(spec.key)] = baked.png
            frames[spec.key] = FrameSet(spec.key, spec.name, spec.columns, spec.rows, baked.advances)
        }
        return Built(fonts, textures, frames)
    }

    private class Baked(val png: ByteArray, val advances: List<Int>)

    private fun bake(spec: ViewportSpec, sourceBytes: (ViewportSource) -> ByteArray?, warn: (String) -> Unit): Baked {
        val images = spec.items.map { it.source }.distinct().associateWith { source ->
            val image = sourceBytes(source)?.let { SafeImages.read(it, ViewportLimits.MAX_SOURCE_SIDE) }
            if (image == null) {
                warn("[GUI] Viewport '${spec.key}': source ${describe(source)} missing, unreadable or larger than ${ViewportLimits.MAX_SOURCE_SIDE} px; element left out.")
            }
            image
        }
        val sheet = ViewportSheet.compose(spec) { images[it] }
        val png = ByteArrayOutputStream().also { ImageIO.write(sheet, "PNG", it) }.toByteArray()
        return Baked(png, ViewportSheet.advances(sheet, spec))
    }

    private fun describe(source: ViewportSource): String = when (source) {
        is ViewportSource.Asset -> "'${source.id}'"
        is ViewportSource.NinePatch -> "nine-patch '${source.key}'"
    }
}
