package btcrenaud.gui.editor.assets

/**
 * Texture identifiers as a font provider expects them in its `file` field.
 *
 * An invalid identifier is not ignored by the client: the whole font falls (client `FontManager`
 * rule, since 1.20). Every value coming from outside (web editor, disk) goes through [isValid]
 * before it enters a provider.
 */
object TextureIds {

    private val NAMESPACE = Regex("[a-z0-9_.-]+")
    private val PATH = Regex("[a-z0-9_./-]+\\.png")

    /** True for `ns:path.png` or `path.png` (namespace `minecraft`), lowercase. */
    fun isValid(id: String): Boolean {
        val separator = id.indexOf(':')
        val namespace = if (separator < 0) "minecraft" else id.substring(0, separator)
        val path = if (separator < 0) id else id.substring(separator + 1)
        return NAMESPACE.matches(namespace) && PATH.matches(path) && !path.contains("..")
    }
}
