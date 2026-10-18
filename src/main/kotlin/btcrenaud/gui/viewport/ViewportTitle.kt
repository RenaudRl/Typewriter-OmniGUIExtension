package btcrenaud.gui.viewport

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import java.util.logging.Logger

/** Position of a scrolling viewport, in steps: column and row of its frame. */
data class ViewportPosition(val column: Int = 0, val row: Int = 0) {
    /**
     * Moved by [dx] / [dy] steps, bounded to the generated positions of the viewports of that name
     * ([frames]). Computed as Long: an extreme delta (`gui:viewport map 2147483647 0`) must not overflow.
     */
    fun moved(dx: Int, dy: Int, frames: Collection<FrameSet>): ViewportPosition {
        val columns = frames.maxOfOrNull { it.columns } ?: 1
        val rows = frames.maxOfOrNull { it.rows } ?: 1
        return ViewportPosition(
            (column.toLong() + dx).coerceIn(0L, columns - 1L).toInt(),
            (row.toLong() + dy).coerceIn(0L, rows - 1L).toInt(),
        )
    }
}

/**
 * The `<gui_viewport:KEY>` tag of a compiled title: the server puts the frame of the current
 * position there ([FrameSet.component]).
 *
 * The published title only carries the key; at render time [withPositions] rewrites it as
 * `<gui_viewport:KEY:column:row>`, an internal form only the server produces. One tag, one
 * resolver, and a title without a position (preview, validation) shows frame 0.
 */
object ViewportTitle {

    const val TAG = "gui_viewport"

    private val PUBLISHED = Regex("<$TAG:([0-9a-f]{8})>")

    private val LOGGER = Logger.getLogger("Typewriter-OmniGUIExtension")

    /** Keys of the viewports that [title] shows. */
    fun keysIn(title: String): Set<String> = PUBLISHED.findAll(title).map { it.groupValues[1] }.toSet()

    /** [title] with every published tag carrying the position [positionOf] returns (null = frame 0). */
    fun withPositions(title: String, positionOf: (key: String) -> ViewportPosition?): String =
        PUBLISHED.replace(title) { match ->
            val key = match.groupValues[1]
            val position = positionOf(key) ?: return@replace match.value
            "<$TAG:$key:${position.column}:${position.row}>"
        }

    private fun warnMissing(key: String) {
        if (ViewportFrames.firstReport("key:$key")) {
            LOGGER.warning("[GUI] <$TAG:$key> has no frames: viewport absent from the generated pack (republish the page, then reload the pack).")
        }
    }

    /** Unknown key: nothing is inserted, and [onMissing] is told (once per key in game). */
    fun resolver(
        frameSetOf: (String) -> FrameSet? = ViewportFrames::get,
        onMissing: (String) -> Unit = ::warnMissing,
    ): TagResolver = TagResolver.resolver(TAG) { args, _ ->
        val key = args.popOr("$TAG needs a viewport key").value()
        val column = if (args.hasNext()) args.pop().asInt().orElse(0) else 0
        val row = if (args.hasNext()) args.pop().asInt().orElse(0) else 0
        val frames = frameSetOf(key)
        if (frames == null) onMissing(key)
        Tag.selfClosingInserting(frames?.component(column, row) ?: Component.empty())
    }
}
