package btcrenaud.gui.viewport

import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage

/**
 * The sheet of one viewport: all its frames stacked top to bottom in a single
 * [ViewportSpec.width] x ([ViewportSpec.height] x frames) image, described by a one-column `bitmap`
 * provider of the font [GuiFonts.viewport].
 *
 * Frame `i` is column `i % columns`, row `i / columns` of the scroll grid: the content is shifted by
 * ([ViewportSpec.offsetX], [ViewportSpec.offsetY]) then cut to the window, so an element that
 * straddles the edge is shown partially.
 */
object ViewportSheet {

    /** Where the texture sits in the pack, for a `file` id of [textureId]. */
    fun zipPath(key: String): String = "assets/${GuiFonts.NAMESPACE}/textures/viewport/$key.png"

    /** The `file` id of the provider. */
    fun textureId(key: String): String = "${GuiFonts.NAMESPACE}:viewport/$key.png"

    /** The sheet; an element whose [image] is null is left out (the caller already reported it). */
    fun compose(spec: ViewportSpec, image: (ViewportSource) -> BufferedImage?): BufferedImage {
        val sheet = BufferedImage(spec.width, spec.height * spec.frameCount, BufferedImage.TYPE_INT_ARGB)
        val graphics = sheet.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
        graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED)
        try {
            for (index in 0 until spec.frameCount) {
                val top = index * spec.height
                val offsetX = spec.offsetX(index % spec.columns)
                val offsetY = spec.offsetY(index / spec.columns)
                graphics.clip = Rectangle(0, top, spec.width, spec.height)
                for (item in spec.items) {
                    val source = image(item.source) ?: continue
                    graphics.drawImage(source, item.x - offsetX, top + item.y - offsetY, item.width, item.height, null)
                }
            }
        } finally {
            graphics.dispose()
        }
        return sheet
    }

    /** Advance of each frame as the client computes it (last opaque column + 1; 1 for an empty frame). */
    fun advances(sheet: BufferedImage, spec: ViewportSpec): List<Int> = (0 until spec.frameCount).map { frame ->
        BitmapGlyphWidth.metrics(sheet, rows = spec.frameCount, columns = 1, height = spec.height, row = frame).advance
    }

    /** The provider: frame N is the character [FrameSet.char] of N, one per row of the sheet. */
    fun provider(spec: ViewportSpec): JsonObject = JsonObject().apply {
        addProperty("type", "bitmap")
        addProperty("file", textureId(spec.key))
        addProperty("ascent", spec.ascent)
        addProperty("height", spec.height)
        add("chars", JsonArray().apply { for (frame in 0 until spec.frameCount) add(FrameSet.char(frame)) })
    }
}
