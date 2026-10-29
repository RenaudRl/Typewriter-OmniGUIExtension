package btcrenaud.gui.editor.web

import com.google.gson.JsonObject

/**
 * Entries that are not menus but open one, and the menu they open.
 *
 * `gui:open <id>` targets a **triggerable** entry, not necessarily a menu: the six quest grids go through a
 * `category_menu` entry that names its grid in `menu`, the shop through an `open_shop` that names its own in `shop`.
 * The editor, which only lists menus, used to refuse those buttons while the engine follows them.
 */
internal object MenuAliasResolver {

    /**
     * Table `entry id -> menu id` for every entry that is not itself a menu.
     *
     * An alias is kept only when a **top-level** field equals exactly the id of a known menu: an entry that names none
     * opens no menu the editor could show, and inventing one would make the preview navigate where the game does not
     * go. An entry that names several is dropped for the same reason: nothing says which one it opens.
     */
    fun resolve(menuIds: Set<String>, entries: List<JsonObject>): Map<String, String> {
        val aliases = LinkedHashMap<String, String>()
        for (entry in entries) {
            val id = entry.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
            if (id.isBlank() || id in menuIds) continue
            val targets = entry.entrySet()
                .asSequence()
                .filter { (key, _) -> key !in IGNORED_FIELDS }
                .mapNotNull { (_, value) -> value?.takeIf { it.isJsonPrimitive }?.asString }
                .filter { it in menuIds }
                .distinct()
                .take(2)
                .toList()
            if (targets.size == 1) aliases[id] = targets.single()
        }
        return aliases
    }

    /**
     * Fields that name a menu without designating the destination.
     *
     * `id`, `entryId`, `name` and `type` carry the entry itself. `baseMenuId` and `parentId` say which **chassis it
     * inherits from**: taking them for a target opened the global chassis instead of the page, and hid the real target
     * of the six quest grids, which name both at once.
     */
    private val IGNORED_FIELDS = setOf("id", "entryId", "name", "type", "baseMenuId", "parentId")
}
