package btcrenaud.gui.editor.web

import com.google.gson.JsonObject

/**
 * The perimeter of what the web editor writes and reads in full: menu entries, recognised by their DECLARED type
 * ([btcrenaud.gui.editor.api.EntrySchemaRegistry.menuTypes]), never by their content. A console command sent with a
 * `layoutPool` and a `mainLayoutId` is still a console command, and the editor must not become a way to write one:
 * every write request checks the entry it replaces AND the entry it sends.
 *
 * [menuTypes] holds the blueprint ids, and a staged `type` must be one of them exactly: `x:open_gui` is not a menu
 * (Typewriter resolves the type by its exact id, so a prefixed one is another type, or none).
 */
internal class MenuScope(private val menuTypes: Set<String>) {

    /** Why a request falls outside the perimeter. [code] is the stable `error` of the answer, [message] is protocol text. */
    enum class Refusal(val code: String, val message: String) {
        NOT_FOUND("notFound", "Entry not found"),
        NOT_A_MENU("notMenu", "Entry is not a menu"),
        TYPE_CHANGED("typeChanged", "The type of a menu cannot change"),
        ID_CHANGED("idChanged", "The id of a menu cannot change"),
        INVALID_ID("invalidId", "A new menu needs an id of lowercase letters, digits and underscores"),
        ID_TAKEN("idTaken", "Another entry already has this id"),
    }

    fun isMenu(entry: JsonObject?): Boolean {
        val type = entry?.typeName() ?: return false
        return type in menuTypes
    }

    /** Reading or changing [existing] in place (fetch, delete, migrate): it must exist and be a menu. */
    fun checkExisting(existing: JsonObject?): Refusal? = when {
        existing == null -> Refusal.NOT_FOUND
        !isMenu(existing) -> Refusal.NOT_A_MENU
        else -> null
    }

    /** Replacing [existing] by [sent] (update, patch): a menu stays the same menu, same type and same id. */
    fun checkReplacement(existing: JsonObject?, sent: JsonObject): Refusal? {
        checkExisting(existing)?.let { return it }
        if (sent.typeName() != existing!!.typeName()) return Refusal.TYPE_CHANGED
        if (sent.idValue() != existing.idValue()) return Refusal.ID_CHANGED
        return null
    }

    /**
     * Creating [sent]: a menu type, and an id that is valid and free on EVERY page ([isTaken]). Typewriter's own panel
     * fails on an entry without id, and two entries sharing one id make every reference to it ambiguous.
     */
    fun checkCreation(sent: JsonObject, isTaken: (String) -> Boolean): Refusal? {
        if (!isMenu(sent)) return Refusal.NOT_A_MENU
        val id = sent.idValue()
        if (id == null || !ENTRY_ID.matches(id)) return Refusal.INVALID_ID
        if (isTaken(id)) return Refusal.ID_TAKEN
        return null
    }

    companion object {
        /** An entry id the editor may create. */
        val ENTRY_ID = Regex("^[a-z0-9_]+$")

        private fun JsonObject.typeName(): String? = get("type")?.takeIf { it.isJsonPrimitive }?.asString
        private fun JsonObject.idValue(): String? = get("id")?.takeIf { it.isJsonPrimitive }?.asString
    }
}
