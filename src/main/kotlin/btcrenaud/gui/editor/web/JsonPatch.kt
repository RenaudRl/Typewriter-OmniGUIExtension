package btcrenaud.gui.editor.web

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Minimal RFC-6902 (JSON Patch) applier over Gson trees.
 *
 * Supports `add`, `replace`, `remove` (the subset emitted by the web editor's diff generator) and `test`. Lenient by
 * design: `replace` on a missing key behaves like `add`, `remove` of a missing key is a no-op. This keeps the editor
 * resilient to entries whose optional fields do not exist yet (e.g. `_gui_states` on a menu that never had states).
 *
 * `test` guards against a concurrent editor: every test is checked against the entry as found, BEFORE anything is
 * written, and all failing paths are reported together in [ConflictException]. Extension to RFC 6902: a `test`
 * without `value` requires the path to be absent, the only way to say "this field did not exist when I loaded the entry".
 */
internal object JsonPatch {

    /** Fields another client changed since the patch was computed; nothing was written. */
    class ConflictException(val paths: List<String>) :
        IllegalStateException("Entry modified elsewhere: ${paths.joinToString().forLog()}")

    fun apply(target: JsonObject, patch: JsonArray): JsonObject {
        val ops = patch.map { element ->
            val op = element.asJsonObject
            val type = op.get("op")?.asString
                ?: throw IllegalArgumentException("Patch op missing 'op'")
            val path = op.get("path")?.asString
                ?: throw IllegalArgumentException("Patch op missing 'path'")
            val tokens = parsePointer(path)
            if (tokens.isEmpty()) throw IllegalArgumentException("Root replacement is not supported")
            Triple(type, path, tokens) to op
        }

        val conflicts = ops
            .filter { (head, _) -> head.first == "test" }
            .filterNot { (head, op) -> valueAt(target, head.third) == op.get("value") }
            .map { (head, _) -> head.second }
        if (conflicts.isNotEmpty()) throw ConflictException(conflicts)

        val result = target.deepCopy()
        for ((head, op) in ops) {
            val (type, _, tokens) = head
            when (type) {
                "test" -> Unit
                "add", "replace" -> {
                    val value = op.get("value")
                        ?: throw IllegalArgumentException("Patch op '$type' missing 'value'")
                    setValue(result, tokens, value, insert = type == "add")
                }
                "remove" -> removeValue(result, tokens)
                else -> throw IllegalArgumentException("Unsupported patch op: ${type.forLog()}")
            }
        }
        return result
    }

    /** The element at [tokens], or `null` when the path does not exist. */
    private fun valueAt(root: JsonElement, tokens: List<String>): JsonElement? {
        val parent = navigate(root, tokens) ?: return null
        val key = tokens.last()
        return when {
            parent.isJsonObject -> parent.asJsonObject.get(key)
            parent.isJsonArray -> key.toIntOrNull()?.takeIf { it in 0 until parent.asJsonArray.size() }
                ?.let { parent.asJsonArray.get(it) }
            else -> null
        }
    }

    /** RFC-6901 pointer to tokens, with ~1 to '/' and ~0 to '~' unescaping. */
    private fun parsePointer(path: String): List<String> {
        if (path.isEmpty()) return emptyList()
        if (!path.startsWith("/")) throw IllegalArgumentException("Invalid pointer: ${path.forLog()}")
        return path.substring(1)
            .split("/")
            .map { it.replace("~1", "/").replace("~0", "~") }
    }

    /** Navigates to the parent of the pointed element. Returns null if the path is broken. */
    private fun navigate(root: JsonElement, tokens: List<String>): JsonElement? {
        var current: JsonElement = root
        for (token in tokens.dropLast(1)) {
            current = when {
                current.isJsonObject -> current.asJsonObject.get(token) ?: return null
                current.isJsonArray -> {
                    val index = token.toIntOrNull() ?: return null
                    val array = current.asJsonArray
                    if (index !in 0 until array.size()) return null
                    array.get(index)
                }
                else -> return null
            }
        }
        return current
    }

    private fun setValue(root: JsonObject, tokens: List<String>, value: JsonElement, insert: Boolean) {
        val parent = navigate(root, tokens)
            ?: throw IllegalArgumentException("Path not found: /${tokens.joinToString("/").forLog()}")
        val key = tokens.last()
        when {
            parent.isJsonObject -> parent.asJsonObject.add(key, value)
            parent.isJsonArray -> {
                val array = parent.asJsonArray
                if (key == "-") {
                    array.add(value)
                    return
                }
                val index = key.toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid array index: ${key.forLog()}")
                when {
                    insert && index in 0..array.size() -> insertAt(array, index, value)
                    !insert && index in 0 until array.size() -> array.set(index, value)
                    !insert && index == array.size() -> array.add(value)
                    else -> throw IllegalArgumentException("Array index out of bounds: $index")
                }
            }
            else -> throw IllegalArgumentException("Cannot set into a primitive at /${tokens.joinToString("/").forLog()}")
        }
    }

    private fun removeValue(root: JsonObject, tokens: List<String>) {
        val parent = navigate(root, tokens) ?: return
        val key = tokens.last()
        when {
            parent.isJsonObject -> parent.asJsonObject.remove(key)
            parent.isJsonArray -> {
                val index = key.toIntOrNull() ?: return
                val array = parent.asJsonArray
                if (index in 0 until array.size()) array.remove(index)
            }
        }
    }

    private fun insertAt(array: JsonArray, index: Int, value: JsonElement) {
        // JsonArray has no insert: rebuild the tail.
        val tail = mutableListOf<JsonElement>()
        while (array.size() > index) {
            tail.add(array.remove(array.size() - 1))
        }
        array.add(value)
        for (element in tail.asReversed()) array.add(element)
    }
}
