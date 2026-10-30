package btcrenaud.gui.resourcepack.reader

/**
 * The id of a custom item of a pack plugin as the editor writes it, `namespace:path` (`default:cap`, `nexo:ruby`,
 * `myitems:ruby`). Only a string of this shape can be built, so a value of this type carries no `..`, no backslash, no
 * empty or `.` segment and no character outside `[A-Za-z0-9_.-]` / `[A-Za-z0-9_./-]`: it can be spliced into a pack path.
 */
@JvmInline
internal value class PackItemId private constructor(val value: String) {

    val namespace: String get() = value.substringBefore(':')
    val path: String get() = value.substringAfter(':')

    companion object {
        // Capitals are allowed: Nexo keeps the case of its item keys. They add no way out of the pack (no '.', '/' or '\').
        private val SHAPE = Regex("^[A-Za-z0-9_.-]{1,64}:[A-Za-z0-9_./-]{1,128}$")

        /** The id, or null when [raw] is not exactly one. */
        fun parse(raw: String?): PackItemId? {
            if (raw == null || !SHAPE.matches(raw) || ".." in raw) return null
            val namespace = raw.substringBefore(':')
            val segments = raw.substringAfter(':').split('/')
            if (namespace == "." || segments.any { it.isEmpty() || it == "." }) return null
            return PackItemId(raw)
        }
    }
}

/**
 * What a pack plugin says about an item, as locations of the pack (`namespace:path`, or a bare `path` in `minecraft`):
 * the item model it points to and the textures it declares. Both optional: the pack's own `items/<path>.json` is read
 * as well.
 */
internal class PackItemHint(val model: String? = null, val textures: List<String> = emptyList())
