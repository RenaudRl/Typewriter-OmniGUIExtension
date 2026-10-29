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

    private fun copyPrimitive(source: JsonObject, target: JsonObject, name: String) {
        source.get(name)?.takeIf { it.isJsonPrimitive }?.let { target.add(name, it.deepCopy()) }
    }

    private companion object {
        fun engineExtensionJson(): JsonArray =
            KoinJavaComponent.get<ExtensionLoader>(ExtensionLoader::class.java).extensionJson
    }
}
