package btcrenaud.gui.editor.validation

import java.awt.image.BufferedImage
import kotlin.math.pow

/** WCAG 2.x contrast arithmetic, kept pure so the colour maths is testable without a menu or a texture. */
internal object TextContrast {

    /** Relative luminance (0 black .. 1 white) of an 0xRRGGBB colour, as defined by WCAG. */
    fun relativeLuminance(rgb: Int): Double {
        val red = linear((rgb shr 16) and 0xFF)
        val green = linear((rgb shr 8) and 0xFF)
        val blue = linear(rgb and 0xFF)
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }

    /** Contrast ratio (1..21) between two relative luminances, whichever is the lighter. */
    fun ratio(first: Double, second: Double): Double {
        val lighter = maxOf(first, second)
        val darker = minOf(first, second)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /** Contrast ratio between two 0xRRGGBB colours. */
    fun ratio(first: Int, second: Int): Double = ratio(relativeLuminance(first), relativeLuminance(second))

    /** What [averageLuminance] saw: the alpha-weighted mean luminance and how much of the region was painted. */
    data class Backdrop(val luminance: Double, val coverage: Double)

    /**
     * Mean relative luminance of the pixels of [region] (x0, y0 inclusive, x1, y1 exclusive), weighted by alpha so a
     * translucent pixel counts for less. Null when the region holds no visible pixel.
     */
    fun averageLuminance(image: BufferedImage, x0: Int, y0: Int, x1: Int, y1: Int): Backdrop? {
        val left = x0.coerceIn(0, image.width)
        val right = x1.coerceIn(left, image.width)
        val top = y0.coerceIn(0, image.height)
        val bottom = y1.coerceIn(top, image.height)
        val pixels = (right - left).toLong() * (bottom - top)
        if (pixels == 0L) return null
        var weighted = 0.0
        var opacity = 0.0
        for (y in top until bottom) for (x in left until right) {
            val argb = image.getRGB(x, y)
            val alpha = (argb ushr 24) / 255.0
            if (alpha == 0.0) continue
            weighted += alpha * relativeLuminance(argb and 0xFFFFFF)
            opacity += alpha
        }
        if (opacity == 0.0) return null
        return Backdrop(weighted / opacity, opacity / pixels)
    }

    private fun linear(channel: Int): Double {
        val srgb = channel / 255.0
        return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
    }
}
