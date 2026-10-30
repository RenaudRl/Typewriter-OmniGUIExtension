package btcrenaud.gui.editor.validation

import java.awt.image.BufferedImage
import kotlin.math.pow
import kotlin.math.roundToInt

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

    /**
     * The container behind a menu's layers: the vanilla chest background (#C6C6C6, also the colour of the theme's
     * `panel_background`, which is private to VanillaTheme). What a transparent pixel shows to the player.
     */
    const val CONTAINER_BACKGROUND = 0xC6C6C6

    /** What [averageLuminance] saw: the mean luminance of the region as the player sees it, and the share of it painted. */
    data class Backdrop(val luminance: Double, val coverage: Double)

    /**
     * Mean relative luminance of what the player sees in [region] (x0, y0 inclusive, x1, y1 exclusive). Each pixel is
     * composed over [background] by its alpha, so a transparent pixel counts as the container behind it. A pixel inside
     * [hole] (x0, y0, x1, y1 in image pixels) is not drawn at all (a nine-patch whose centre is not filled) and shows the
     * background too. [Backdrop.coverage] is the mean alpha of the region: 0 when nothing paints it. Null when the region
     * is empty.
     */
    fun averageLuminance(
        image: BufferedImage,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        background: Int = CONTAINER_BACKGROUND,
        hole: IntArray? = null,
    ): Backdrop? {
        val left = x0.coerceIn(0, image.width)
        val right = x1.coerceIn(left, image.width)
        val top = y0.coerceIn(0, image.height)
        val bottom = y1.coerceIn(top, image.height)
        val pixels = (right - left).toLong() * (bottom - top)
        if (pixels == 0L) return null
        var luminance = 0.0
        var opacity = 0.0
        for (y in top until bottom) for (x in left until right) {
            val inHole = hole != null && x >= hole[0] && y >= hole[1] && x < hole[2] && y < hole[3]
            val argb = if (inHole) 0 else image.getRGB(x, y)
            val alpha = (argb ushr 24) / 255.0
            luminance += relativeLuminance(composite(argb and 0xFFFFFF, alpha, background))
            opacity += alpha
        }
        return Backdrop(luminance / pixels, opacity / pixels)
    }

    /** [rgb] drawn at [alpha] over [background], channel by channel (0xRRGGBB). */
    private fun composite(rgb: Int, alpha: Double, background: Int): Int {
        fun channel(shift: Int): Int {
            val drawn = (rgb shr shift) and 0xFF
            val behind = (background shr shift) and 0xFF
            return (alpha * drawn + (1 - alpha) * behind).roundToInt()
        }
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun linear(channel: Int): Double {
        val srgb = channel / 255.0
        return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
    }
}
