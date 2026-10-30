package btcrenaud.gui.render

import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.TextDecoration
import java.awt.Color
import java.awt.image.BufferedImage

/** A glyph placed on the title line: [x] is its cursor position from the start of the title, in GUI pixels. */
data class PlacedGlyph(val x: Int, val codepoint: Int, val font: Key, val color: Int, val glyph: ClientGlyph)

/**
 * Lays a title out as the 26.3 client does (`Font.drawInBatch` over a [Component]): the style is inherited
 * from the parents, every codepoint takes the glyph [ClientFonts] resolves in its font, the cursor moves by
 * the glyph advance (+ 1 for a bold bitmap, the client's bold offset), and nothing else moves it.
 */
class ClientTitleRenderer(private val fonts: ClientFonts) {

    fun layout(title: Component): List<PlacedGlyph> {
        val placed = mutableListOf<PlacedGlyph>()
        var cursor = 0
        fun walk(component: Component, font: Key, color: Int, bold: Boolean) {
            val ownFont = component.font() ?: font
            val ownColor = component.color()?.value() ?: color
            val ownBold = when (component.decoration(TextDecoration.BOLD)) {
                TextDecoration.State.TRUE -> true
                TextDecoration.State.FALSE -> false
                else -> bold
            }
            require(component is TextComponent) { "only text components reach a title: $component" }
            component.content().codePoints().forEach { codepoint ->
                val glyph = fonts.glyph(ownFont, codepoint)
                placed += PlacedGlyph(cursor, codepoint, ownFont, ownColor, glyph)
                cursor += glyph.advance + if (ownBold && glyph !is SpaceGlyph) 1 else 0
            }
            component.children().forEach { walk(it, ownFont, ownColor, ownBold) }
        }
        walk(title, VanillaAlphabet.KEY, TITLE_COLOR, false)
        return placed
    }

    /**
     * Paints [placed] on [canvas] with the title starting at ([originX], [titleY]) in container pixels, the
     * container's top-left corner at ([left], [top]) of the canvas. A glyph whose sheet is unknown (vanilla
     * sheet without a client jar) is drawn as a box of its advance.
     */
    fun paint(placed: List<PlacedGlyph>, canvas: BufferedImage, left: Int, top: Int, originX: Int, titleY: Int) {
        for (glyph in placed) {
            val cell = glyph.glyph as? BitmapCell ?: continue
            val x = left + originX + glyph.x
            val y = top + titleY + BASELINE_ASCENT - cell.ascent
            if (cell.image == null) {
                fillBox(canvas, x, y, cell.advance - 1, cell.height, glyph.color)
            } else {
                blit(canvas, cell, x, y, glyph.color)
            }
        }
    }

    private fun blit(canvas: BufferedImage, cell: BitmapCell, x: Int, y: Int, color: Int) {
        val scale = cell.height.toDouble() / cell.cellHeight
        val width = (cell.cellWidth * scale + 0.5).toInt()
        for (dy in 0 until cell.height) for (dx in 0 until width) {
            val sx = cell.cellX + (dx / scale).toInt().coerceAtMost(cell.cellWidth - 1)
            val sy = cell.cellY + (dy / scale).toInt().coerceAtMost(cell.cellHeight - 1)
            blend(canvas, x + dx, y + dy, tint(cell.image!!.getRGB(sx, sy), color))
        }
    }

    private fun fillBox(canvas: BufferedImage, x: Int, y: Int, width: Int, height: Int, color: Int) {
        for (dy in 1 until height) for (dx in 0 until width.coerceAtLeast(1)) {
            blend(canvas, x + dx, y + dy, (0x99 shl 24) or (color and 0xFFFFFF))
        }
    }

    companion object {
        /** Colour of a container title without colour (`0x404040`). */
        const val TITLE_COLOR = 0x404040

        /** A glyph of ascent 7 has its top on the title line (`titleLabelY`). */
        const val BASELINE_ASCENT = 7

        /** The texture colour multiplied by the text colour, as the client's text shader does. */
        fun tint(argb: Int, color: Int): Int {
            val c = Color(color)
            val r = (argb shr 16 and 0xFF) * c.red / 255
            val g = (argb shr 8 and 0xFF) * c.green / 255
            val b = (argb and 0xFF) * c.blue / 255
            return (argb and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }

        fun blend(canvas: BufferedImage, x: Int, y: Int, argb: Int) {
            if (x !in 0 until canvas.width || y !in 0 until canvas.height) return
            val alpha = (argb ushr 24) / 255.0
            if (alpha == 0.0) return
            val under = canvas.getRGB(x, y)
            fun mix(shift: Int) = ((argb shr shift and 0xFF) * alpha + (under shr shift and 0xFF) * (1 - alpha)).toInt()
            canvas.setRGB(x, y, (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0))
        }
    }
}
