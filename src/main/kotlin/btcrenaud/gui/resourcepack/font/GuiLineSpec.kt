package btcrenaud.gui.resourcepack.font

import com.google.gson.JsonElement
import net.kyori.adventure.key.InvalidKeyException
import net.kyori.adventure.key.Key

/** Where a `<gui_line>` text sits inside its width. */
enum class LineAlign { LEFT, CENTER, RIGHT }

/**
 * Arguments of `<gui_line:T:ALIGN:W:ALPHABET>`.
 *
 * @property ascent `T`: ascent aimed at the TOP of the text, like the vanilla ascent (negative allowed).
 * @property width `W`: width, in pixels, the text is aligned in.
 * @property alphabet key of the base font (`ns:path`).
 */
data class GuiLineSpec(val ascent: Int, val align: LineAlign, val width: Int, val alphabet: Key) {

    /** Pixels to advance before a text [textWidth] wide; never negative: a text too long overflows to the right. */
    fun lead(textWidth: Int): Int = when (align) {
        LineAlign.LEFT -> 0
        LineAlign.CENTER -> (width - textWidth) / 2
        LineAlign.RIGHT -> width - textWidth
    }.coerceAtLeast(0)

    companion object {
        const val TAG = "gui_line"

        private val OPENING = Regex("<$TAG:([^<>]*)>")

        /**
         * [arguments] as MiniMessage splits them: it cuts on every `:`, so the alphabet key
         * (`uicore:text/d0`) arrives in several pieces, glued back together here. Null when an
         * argument is unreadable.
         */
        fun parse(arguments: List<String>): GuiLineSpec? {
            if (arguments.size < 4) return null
            val ascent = arguments[0].toIntOrNull() ?: return null
            val align = LineAlign.entries.firstOrNull { it.name.equals(arguments[1], ignoreCase = true) } ?: return null
            val width = arguments[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val alphabet = try {
                Key.key(arguments.drop(3).joinToString(":"))
            } catch (_: InvalidKeyException) {
                return null
            }
            return GuiLineSpec(ascent, align, width, alphabet)
        }

        /** Every opening `<gui_line:...>` tag of [text], with its reading (null when unreadable). */
        fun scan(text: String): List<Pair<String, GuiLineSpec?>> =
            OPENING.findAll(text).map { it.value to parse(it.groupValues[1].split(':')) }.toList()

        /** The readable tags of [text]. */
        fun findIn(text: String): List<GuiLineSpec> = scan(text).mapNotNull { it.second }

        /**
         * The title texts of [node] with their JSON path: every string held by a `title` key,
         * wherever it is (menu title, view title).
         */
        fun titles(node: JsonElement, path: String = ""): List<Pair<String, String>> = when {
            node.isJsonObject -> node.asJsonObject.entrySet().flatMap { (key, value) ->
                val childPath = if (path.isEmpty()) key else "$path.$key"
                if (key == "title" && value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                    listOf(childPath to value.asString)
                } else {
                    titles(value, childPath)
                }
            }
            node.isJsonArray -> node.asJsonArray.flatMapIndexed { index, child -> titles(child, "$path[$index]") }
            else -> emptyList()
        }
    }
}
