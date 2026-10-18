package btcrenaud.gui.viewport

import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.MagicDigitFontGenerator
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import java.util.concurrent.ConcurrentHashMap

/** The generated frames of a viewport: what the render needs to compose its title. */
data class FrameSet(
    val key: String,
    val name: String,
    val columns: Int,
    val rows: Int,
    /** Measured advance of each frame, in glyph order. */
    val advances: List<Int>,
) {
    /** Index of the frame at ([column], [row]), bounded to the world. */
    fun frame(column: Int, row: Int): Int =
        row.coerceIn(0, rows - 1) * columns + column.coerceIn(0, columns - 1)

    /**
     * The frame, then a step back of its advance: the title cursor comes out where it went in, like
     * a `<gui_line>`. White, because the client multiplies the glyph by the title colour (grey
     * 0x404040 by default) — same reason as `GLYPH_TINT` on the editor side.
     */
    fun component(column: Int, row: Int): Component {
        val frame = frame(column, row)
        return Component.text()
            .append(Component.text(char(frame)).font(GuiFonts.viewport(key)).color(NamedTextColor.WHITE))
            .append(MagicDigitFontGenerator.spaceComponent(-advances[frame]))
            .decoration(TextDecoration.BOLD, false)
            .build()
    }

    companion object {
        /** Codepoint of frame 0 in the dedicated font `gui:viewport/<key>`; frame N is this + N. */
        const val FIRST_CODEPOINT = 0xE000

        /** The character of frame [frame] in the dedicated font. */
        fun char(frame: Int): String = String(Character.toChars(FIRST_CODEPOINT + frame))
    }
}

/**
 * Frames of the last generated pack, by key. Replaced as a whole by the generation (IO thread),
 * read by the title render (region threads): an immutable map behind a `@Volatile`.
 */
object ViewportFrames {

    @Volatile
    private var byKey: Map<String, FrameSet> = emptyMap()

    private val reported = ConcurrentHashMap.newKeySet<String>()

    operator fun get(key: String): FrameSet? = byKey[key]

    /**
     * To be called only when the pack carrying [frames] is written: the previous generation stays in
     * service until the next one succeeds. Re-arms [firstReport], so a later failure is reported again.
     */
    fun replace(frames: Map<String, FrameSet>) {
        byKey = frames.toMap()
        reported.clear()
    }

    /**
     * True the first time [subject] ("key without frames", "name without viewport"...) is reported
     * since the last [replace]: the caller then logs only once per failure.
     */
    fun firstReport(subject: String): Boolean = reported.add(subject)
}
