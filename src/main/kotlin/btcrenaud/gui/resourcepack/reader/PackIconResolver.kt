package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.editor.assets.PngHeader
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser

/**
 * Finds the flat icon of a custom item in the files of a resource pack: the item definition (`assets/<ns>/items/<path>.json`,
 * 1.21.4+) points to an item model, whose `layer0` texture (or, for a block-shaped model, its first texture) is the
 * PNG. Models without textures are followed through `parent`, a few levels deep. Nothing the pack says leaves the pack:
 * every location is checked against [LOCATION] before it becomes a file name, and the files are read by [PackFiles].
 *
 * Order of the attempts: the model the plugin names ([PackItemHint.model]), the model of the item definition, the legacy
 * `item/<path>` and `<path>` models, then the textures the plugin declares and the same two names as textures. The first
 * PNG wins. A model, a definition or a texture that is missing, too large or not what it should be is skipped, never
 * an error; only an [java.io.IOException] of the source goes up.
 */
internal object PackIconResolver {

    /** The largest PNG served, the same bound as the Typewriter icons. */
    const val MAX_PNG_BYTES = 64 * 1024

    /** A model or an item definition: far above a hand-written one, far below a baked 3D model. */
    const val MAX_JSON_BYTES = 256 * 1024

    private const val MAX_PARENTS = 4
    private const val MAX_NODES = 512
    private const val MAX_DEPTH = 24

    private val LOCATION = Regex("^(?:([a-z0-9_.-]{1,64}):)?([a-z0-9_./-]{1,200})$")

    /** The PNG of the icon of [id], or null. */
    fun icon(files: PackFiles, id: PackItemId, hint: PackItemHint): ByteArray? {
        val namespace = id.namespace
        val path = id.path
        val models = buildList {
            hint.model?.let(::add)
            definitionModel(files, namespace, path)?.let(::add)
            add("$namespace:item/$path")
            add("$namespace:$path")
        }
        for (model in models) {
            val texture = modelTexture(files, model, MAX_PARENTS) ?: continue
            texture(files, texture)?.let { return it }
        }
        val textures = hint.textures + listOf("$namespace:item/$path", "$namespace:$path")
        return textures.firstNotNullOfOrNull { texture(files, it) }
    }

    /** `assets/<ns>/items/<path>.json`: the first model it names, depth first. */
    private fun definitionModel(files: PackFiles, namespace: String, path: String): String? {
        val json = json(files, "assets/$namespace/items/$path.json") ?: return null
        var budget = MAX_NODES
        fun firstModel(element: JsonElement, depth: Int): String? {
            if (depth > MAX_DEPTH || --budget < 0) return null
            return when {
                element.isJsonObject -> {
                    val named = element.asJsonObject.get("model")
                    if (named != null && named.isJsonPrimitive && named.asJsonPrimitive.isString) named.asString
                    else element.asJsonObject.entrySet().firstNotNullOfOrNull { firstModel(it.value, depth + 1) }
                }
                element.isJsonArray -> element.asJsonArray.firstNotNullOfOrNull { firstModel(it, depth + 1) }
                else -> null
            }
        }
        return firstModel(json, 0)
    }

    /** The texture location of a model: `layer0`, else the first concrete texture, else that of its `parent`. */
    private fun modelTexture(files: PackFiles, model: String, parents: Int): String? {
        val (namespace, path) = split(model) ?: return null
        val json = json(files, "assets/$namespace/models/$path.json")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val textures = json.get("textures")?.takeIf { it.isJsonObject }?.asJsonObject
        val concrete = textures?.entrySet()?.mapNotNull { (key, value) -> concreteTexture(value)?.let { key to it } }.orEmpty()
        concrete.firstOrNull { it.first == "layer0" }?.let { return qualified(it.second) }
        concrete.firstOrNull()?.let { return qualified(it.second) }
        val parent = json.get("parent")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        return if (parent != null && parents > 0) modelTexture(files, qualified(parent), parents - 1) else null
    }

    /** A texture value that names a file; `#name` points to another entry of the same model and is no file. */
    private fun concreteTexture(value: JsonElement): String? =
        value.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.takeIf { !it.startsWith("#") }

    /** The PNG of a texture location, or null: absent, too large, not a PNG, or announcing more than [PngHeader.MAX_SIDE] pixels a side. */
    private fun texture(files: PackFiles, location: String): ByteArray? {
        val (namespace, path) = split(location.removeSuffix(".png")) ?: return null
        val bytes = files.read("assets/$namespace/textures/$path.png", MAX_PNG_BYTES) ?: return null
        // The header is judged before any decoder sees the bytes: 64 KiB can announce 30000 x 30000 pixels.
        return bytes.takeIf { PngHeader.dimensions(it)?.withinLimits == true }
    }

    private fun json(files: PackFiles, name: String): JsonElement? {
        val bytes = files.read(name, MAX_JSON_BYTES) ?: return null
        return try {
            JsonParser.parseString(String(bytes, Charsets.UTF_8))
        } catch (_: JsonParseException) {
            null
        }
    }

    /** `namespace:path`, or `path` alone in `minecraft`; null for anything that is not a plain location. */
    private fun split(location: String): Pair<String, String>? {
        if (".." in location) return null
        val match = LOCATION.matchEntire(location) ?: return null
        val path = match.groupValues[2]
        if (path.startsWith("/") || path.endsWith("/") || "//" in path) return null
        return match.groupValues[1].ifEmpty { "minecraft" } to path
    }

    /** A location in a model or texture value: without a namespace it is a `minecraft` one, as the client reads it. */
    private fun qualified(location: String): String =
        if (':' in location) location else "minecraft:$location"
}
