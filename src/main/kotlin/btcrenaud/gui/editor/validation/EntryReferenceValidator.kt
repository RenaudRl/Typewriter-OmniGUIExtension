package btcrenaud.gui.editor.validation

import btcrenaud.gui.editor.validation.MenuValidationService.Issue
import btcrenaud.gui.editor.validation.MenuValidationService.PoolLayout
import btcrenaud.gui.editor.validation.MenuValidationService.Severity
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Entry references of a menu that point nowhere: the fact of a slot criteria or modifier, the `gui_storage` of a
 * storage layout, the `gui_leaderboard` of a leaderboard layout.
 *
 * The runtime is silent about them (a criteria reads 0, a modifier writes nothing, the layout shows nothing), so the
 * author hears it here. Warnings only: an author may build the menu before the entries it names.
 * A reference is an entry id (`Ref` is stored as its id); [lookupEntry] answers for every staged page.
 */
internal object EntryReferenceValidator {

    private const val STORAGE_TYPE = "gui_storage"
    private const val LEADERBOARD_TYPE = "gui_leaderboard"

    /** Item lists of a layout value that carry `GuiItemData`. */
    private const val ITEMS = "items"
    private val SINGLE_ITEMS = listOf("previousButton", "nextButton")

    fun validate(pool: List<PoolLayout>, lookupEntry: (String) -> JsonObject?, issues: MutableList<Issue>) {
        for (layout in pool) {
            when (layout.case) {
                "storage" -> checkStorage(layout, lookupEntry, issues)
                "leaderboard" -> checkTyped(layout, "leaderboard", LEADERBOARD_TYPE, lookupEntry, issues)
            }
            for ((path, item) in itemsOf(layout)) checkFacts(layout, path, item, lookupEntry, issues)
        }
    }

    private fun checkStorage(layout: PoolLayout, lookupEntry: (String) -> JsonObject?, issues: MutableList<Issue>) {
        if (layout.value.string("entry").isNullOrBlank()) {
            issues += Issue(
                Severity.WARNING, "storage.entry.missing",
                "Storage '${layout.id}' references no gui_storage entry: it displays nothing and stores nothing.",
                editorId = layout.editorId, path = "${layout.path}.entry",
            )
            return
        }
        checkTyped(layout, "entry", STORAGE_TYPE, lookupEntry, issues)
    }

    /** A blank reference is left to the caller (it has its own message); a named one must exist with [type]. */
    private fun checkTyped(
        layout: PoolLayout,
        field: String,
        type: String,
        lookupEntry: (String) -> JsonObject?,
        issues: MutableList<Issue>,
    ) {
        val id = layout.value.string(field)?.takeIf { it.isNotBlank() } ?: return
        val prefix = layout.case
        val target = lookupEntry(id)
        if (target == null) {
            issues += Issue(
                Severity.WARNING, "$prefix.entry.unresolved",
                "${prefix.replaceFirstChar(Char::uppercase)} '${layout.id}': no entry has the id '$id', so it displays nothing.",
                editorId = layout.editorId, path = "${layout.path}.$field",
            )
            return
        }
        val actual = target.string("type")?.substringAfterLast(':')
        if (actual != type) issues += Issue(
            Severity.WARNING, "$prefix.entry.wrongType",
            "${prefix.replaceFirstChar(Char::uppercase)} '${layout.id}': '$id' is a '$actual' entry, not a '$type', so it displays nothing.",
            editorId = layout.editorId, path = "${layout.path}.$field",
        )
    }

    private fun checkFacts(
        layout: PoolLayout,
        itemPath: String,
        item: JsonObject,
        lookupEntry: (String) -> JsonObject?,
        issues: MutableList<Issue>,
    ) {
        val editorId = item.string("editorId")
        for (kind in listOf("criteria", "modifiers")) {
            val list = item.get(kind)?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            list.forEachIndexed { index, element ->
                val fact = (element as? JsonObject)?.string("fact")?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
                if (lookupEntry(fact) != null) return@forEachIndexed
                val effect = if (kind == "criteria") "the criteria reads 0" else "the modifier changes nothing"
                issues += Issue(
                    Severity.WARNING, "slot.fact.unresolved",
                    "Layout '${layout.id}': $kind fact '$fact' matches no entry, so $effect.",
                    editorId = editorId, path = "$itemPath.$kind[$index].fact",
                )
            }
        }
    }

    private fun itemsOf(layout: PoolLayout): List<Pair<String, JsonObject>> {
        val listed = layout.value.get(ITEMS)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapIndexedNotNull { index, element -> (element as? JsonObject)?.let { "${layout.path}.$ITEMS[$index]" to it } }
            .orEmpty()
        val single = SINGLE_ITEMS.mapNotNull { key -> (layout.value.get(key) as? JsonObject)?.let { "${layout.path}.$key" to it } }
        return listed + single
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString
}
