package btcrenaud.gui.editor.assets

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/**
 * The default base textures of the GUI pack: a Vanilla-looking theme (grey bevels, black outlines, white veil on
 * hover) drawn by this code, rectangle by rectangle.
 *
 * Provenance: no pixel of any Mojang texture is read, copied or traced. Every texture below is a handful of
 * rectangles and one triangle; the only thing shared with the game is the palette (plain grey values), which is a
 * fact and not a drawing. Nothing is embedded in the jar as an image either: the PNGs exist only when
 * [StandalonePackGenerator.ensureDefaultAssets] writes them to the pack folder, where an admin may replace any of them
 * (same name, same size) from the web editor or by hand.
 *
 * The BTC server keeps its own theme in its own extension; this one is the public default.
 */
internal object VanillaTheme {

    private const val BUTTON_WIDTH = 176
    private const val BUTTON_HEIGHT = 18
    private const val SLOT = 18

    private val BLACK = argb(0x000000)
    private val WHITE = argb(0xFFFFFF)
    private val PANEL_GREY = argb(0xC6C6C6)
    private val WELL_GREY = argb(0x8B8B8B)
    private val SHADE = argb(0x555555)
    private val DEEP_SHADE = argb(0x373737)
    private val ARROW_GREY = argb(0x404040)
    private val ARROW_SHINE = argb(0xFFFFFF, alpha = 200)
    private val VEIL = argb(0xFFFFFF, alpha = 128)

    /** Half widths of the arrow rows, tip first (an 18x18 picture: tip at row 5, base at row 13). */
    private val ARROW_HALF_WIDTHS = intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 5)

    /** Texture names (no extension) in the order they are written. */
    val NAMES: List<String> = listOf(
        "button_default", "button_hover", "panel_background", "slot_highlight",
        "scroll_up", "scroll_down", "tilemap_grid", "padding_1", "padding_8",
        "demo_frame", "demo_map", "demo_skill_tree",
    )

    /** Every base texture, by name. */
    fun images(): Map<String, BufferedImage> = linkedMapOf(
        "button_default" to button(BUTTON_WIDTH, BUTTON_HEIGHT, hover = false),
        "button_hover" to button(BUTTON_WIDTH, BUTTON_HEIGHT, hover = true),
        "panel_background" to panel(176, 96),
        "slot_highlight" to slotHighlight(),
        "scroll_up" to arrow(up = true),
        "scroll_down" to arrow(up = false),
        "tilemap_grid" to tilemap(),
        "padding_1" to spacer(1, 8),
        "padding_8" to spacer(8, 8),
        // The pictures the demo menus scroll and stretch ([DemoPictures]); a server may use or replace them like the rest.
        "demo_frame" to DemoPictures.frame(),
        "demo_map" to DemoPictures.map(),
        "demo_skill_tree" to DemoPictures.skillTree(),
    )

    /** [images] as PNG bytes. */
    fun textures(): Map<String, ByteArray> = images().mapValues { (_, image) -> png(image) }

    private fun button(width: Int, height: Int, hover: Boolean): BufferedImage {
        val edge = if (hover) WHITE else BLACK
        val light = if (hover) argb(0xA8ACD6) else argb(0xA5A5A5)
        val fill = if (hover) argb(0x7B80AE) else argb(0x707070)
        val dark = if (hover) argb(0x474B72) else argb(0x3E3E3E)
        return image(width, height) {
            rect(0, 0, width, height, edge)
            rect(1, 1, width - 2, height - 2, fill)
            rect(1, 1, width - 2, 1, light)
            rect(1, 1, 1, height - 2, light)
            rect(1, height - 3, width - 2, 2, dark)
            rect(width - 2, 1, 1, height - 2, dark)
        }
    }

    private fun panel(width: Int, height: Int): BufferedImage = image(width, height) {
        rect(0, 0, width, height, BLACK)
        rect(1, 1, width - 2, height - 2, PANEL_GREY)
        rect(1, 1, width - 3, 2, WHITE)
        rect(1, 1, 2, height - 3, WHITE)
        rect(3, height - 3, width - 4, 2, SHADE)
        rect(width - 3, 3, 2, height - 4, SHADE)
        rect(width - 3, 1, 2, 2, PANEL_GREY)
        rect(1, height - 3, 2, 2, PANEL_GREY)
        // Rounded outline: the four corner pixels stay transparent.
        for ((x, y) in listOf(0 to 0, width - 1 to 0, 0 to height - 1, width - 1 to height - 1)) set(x, y, 0)
    }

    private fun slotHighlight(): BufferedImage = image(SLOT, SLOT) { rect(1, 1, SLOT - 2, SLOT - 2, VEIL) }

    private fun arrow(up: Boolean): BufferedImage = image(SLOT, SLOT) {
        // The shine is the same triangle one pixel down and right, drawn first so the grey one covers it.
        for ((offset, color) in listOf(1 to ARROW_SHINE, 0 to ARROW_GREY)) {
            ARROW_HALF_WIDTHS.forEachIndexed { row, half ->
                val y = if (up) 5 + row else 13 - row
                for (x in 9 - half..9 + half) set(x + offset, y + offset, color)
            }
        }
    }

    /** 9 x 5 wells of one slot each, from pixel (0, 0): the picture is laid over the slots of a chest. */
    private fun tilemap(): BufferedImage = image(176, 90) {
        rect(0, 0, 176, 90, PANEL_GREY)
        for (row in 0 until 5) for (column in 0 until 9) {
            val x = column * SLOT
            val y = row * SLOT
            rect(x, y, SLOT, SLOT, WELL_GREY)
            rect(x, y, SLOT, 1, DEEP_SHADE)
            rect(x, y, 1, SLOT, DEEP_SHADE)
            rect(x, y + SLOT - 1, SLOT, 1, WHITE)
            rect(x + SLOT - 1, y, 1, SLOT, WHITE)
            set(x + SLOT - 1, y, WELL_GREY)
            set(x, y + SLOT - 1, WELL_GREY)
        }
    }

    /** Transparent spacer: advances the title cursor without drawing anything. */
    private fun spacer(width: Int, height: Int): BufferedImage = image(width, height) {}

    private fun png(image: BufferedImage): ByteArray = ByteArrayOutputStream().use { out ->
        check(ImageIO.write(image, "PNG", out)) { "no PNG writer" }
        out.toByteArray()
    }

    private fun argb(rgb: Int, alpha: Int = 255): Int = (alpha shl 24) or rgb

    private class Canvas(val target: BufferedImage) {
        fun set(x: Int, y: Int, color: Int) {
            if (x in 0 until target.width && y in 0 until target.height) target.setRGB(x, y, color)
        }

        fun rect(x: Int, y: Int, width: Int, height: Int, color: Int) {
            for (yy in y until y + height) for (xx in x until x + width) set(xx, yy, color)
        }
    }

    private fun image(width: Int, height: Int, draw: Canvas.() -> Unit): BufferedImage =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { Canvas(it).draw() }
}
