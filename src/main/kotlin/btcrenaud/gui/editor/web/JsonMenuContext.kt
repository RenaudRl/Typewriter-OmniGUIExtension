package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.api.MenuEditContext
import com.google.gson.JsonObject

/** A [MenuEditContext] view over a raw staging entry, so the button-type route judges a menu as the validation does. */
internal fun jsonMenuContext(entry: JsonObject): MenuEditContext = object : MenuEditContext {
    override val entryId: String =
        entry.get("id")?.takeIf { it.isJsonPrimitive }?.asString
            ?: entry.get("entryId")?.takeIf { it.isJsonPrimitive }?.asString ?: ""

    override val entryType: String =
        entry.get("type")?.takeIf { it.isJsonPrimitive }?.asString ?: "open_gui"

    override fun stringField(name: String): String? =
        entry.get(name)?.takeIf { it.isJsonPrimitive }?.asString
}
