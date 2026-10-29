package btcrenaud.gui.editor.web

/**
 * Decides whether a staging entry is offered by a reference picker of the editor.
 *
 * The editor protocol always sends the `filterContains` key: a picker that accepts any entry sends an empty list
 * rather than omitting the key. An empty list must therefore admit everything: a `none {}` over an empty list would
 * reject every entry, and the picker would look empty without any error.
 */
internal object EntryTypeFilter {

    fun matches(type: String, filterContains: List<String>): Boolean =
        filterContains.isEmpty() || filterContains.any { type.contains(it, ignoreCase = true) }
}
