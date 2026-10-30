package btcrenaud.gui.editor.api

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.typewritermc.loader.ExtensionLoader
import org.koin.java.KoinJavaComponent

/**
 * Exposes the same generated data blueprints that Typewriter uses to deserialize entries. This keeps the web editor
 * aligned with every loaded extension instead of maintaining a second, manually drifting field list.
 *
 * [extensions] is the engine's `ExtensionLoader.extensionJson` (one object per loaded extension, with its `entries`);
 * a function so that the engine is resolved when asked, not when the extension initializes, and so that a test can
 * hand in its own.
 */
internal class EntrySchemaRegistry(
    private val extensions: () -> JsonArray = ::engineExtensionJson,
) {

    fun all(): JsonArray {
        val result = JsonArray()
        val seen = mutableSetOf<String>()
        for (extensionJson in extensions()) {
            if (!extensionJson.isJsonObject) continue
            val entries = extensionJson.asJsonObject.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            for (entry in entries) {
                if (!entry.isJsonObject) continue
                val source = entry.asJsonObject
                val id = source.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                if (!seen.add(id)) continue

                result.add(JsonObject().apply {
                    addProperty("id", id)
                    copyPrimitive(source, this, "name")
                    copyPrimitive(source, this, "description")
                    copyPrimitive(source, this, "className")
                    copyPrimitive(source, this, "extension")
                    source.get("tags")?.takeIf { it.isJsonArray }?.let { add("tags", it.deepCopy()) }
                    source.get("dataBlueprint")?.let { add("dataBlueprint", it.deepCopy()) }
                    source.get("variableDataBlueprint")?.let { add("variableDataBlueprint", it.deepCopy()) }
                })
            }
        }
        return result
    }

    /**
     * Names of the context keys declared by the loaded entries, deduplicated and sorted.
     *
     * A `globalContextKey` field designates one of them: without this list the editor can only ask for a name by guess,
     * and a typo shows up at run time.
     */
    fun contextKeyNames(): List<String> {
        val names = sortedSetOf<String>()
        for (extensionJson in extensions()) {
            if (!extensionJson.isJsonObject) continue
            val entries = extensionJson.asJsonObject.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            for (entry in entries) {
                if (!entry.isJsonObject) continue
                val keys = entry.asJsonObject.get("contextKeys")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                for (key in keys) {
                    if (!key.isJsonObject) continue
                    key.asJsonObject.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.let { names.add(it) }
                }
            }
        }
        return names.toList()
    }

    /**
     * The entry types the web editor may treat as menus, from what the loaded extensions DECLARE, never from the content
     * of a staged entry: `open_gui` always; a type tagged [MENU_TAG]; a type whose generated blueprint declares the
     * OmniGUI layout contract, `layoutPool` (a list of layouts) and `mainLayoutId` (a string). Extensions have no common
     * menu interface, so the blueprint (generated from the entry class) is the narrowest declared fact they share.
     * Only `open_gui` when the engine cannot be read: the editor then edits less, never more.
     */
    fun menuTypes(): Set<String> {
        val types = mutableSetOf(OPEN_GUI)
        val loaded = runCatching { extensions() }.getOrNull() ?: return types
        for (extensionJson in loaded) {
            val entries = extensionJson.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            for (entry in entries) {
                val source = entry.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val id = source.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                if (hasMenuTag(source) || declaresLayoutContract(source)) types += id
            }
        }
        return types
    }

    private fun hasMenuTag(source: JsonObject): Boolean =
        source.get("tags")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.any { it.isJsonPrimitive && it.asString == MENU_TAG } == true

    private fun declaresLayoutContract(source: JsonObject): Boolean {
        val fields = source.get("dataBlueprint")?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("fields")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        val pool = fields.get("layoutPool")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        val main = fields.get("mainLayoutId")?.takeIf { it.isJsonObject }?.asJsonObject ?: return false
        val poolItem = pool.get("type")?.takeIf { it.isJsonObject }?.asJsonObject
        return pool.kind() == "list" && poolItem?.kind() == "algebraic" && main.kind() == "primitive"
    }

    private fun JsonObject.kind(): String? = get("kind")?.takeIf { it.isJsonPrimitive }?.asString

    /** The blueprint whose id is [type] (a namespaced `ext:id` is cut to its last segment); every blueprint when [type] is blank. */
    fun forType(type: String?): JsonArray {
        val requested = type?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
        if (requested == null) return all()
        return JsonArray().apply {
            for (schema in all()) {
                if (schema.asJsonObject.get("id")?.asString == requested) add(schema)
            }
        }
    }

    /**
     * Whether a loaded extension declares the entry type [type] (namespace ignored, as in [forType]). True when the
     * engine cannot be read: the caller then behaves as before the check existed.
     */
    fun declares(type: String): Boolean =
        type.isNotBlank() && runCatching { forType(type).size() > 0 }.getOrDefault(true)

    private fun copyPrimitive(source: JsonObject, target: JsonObject, name: String) {
        source.get(name)?.takeIf { it.isJsonPrimitive }?.let { target.add(name, it.deepCopy()) }
    }

    companion object {
        /** OmniGUI's own menu entry. */
        const val OPEN_GUI = "open_gui"

        /** The tag `open_gui` carries; an extension's menu entry declares itself a menu with `@Tags("gui_menu")`. */
        const val MENU_TAG = "gui_menu"

        private fun engineExtensionJson(): JsonArray =
            KoinJavaComponent.get<ExtensionLoader>(ExtensionLoader::class.java).extensionJson
    }
}
