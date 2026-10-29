package btcrenaud.gui.editor.web

import btcrenaud.gui.ButtonTextStyle
import btcrenaud.gui.configuredButtonText
import btcrenaud.gui.editor.assets.CustomAssetStore
import btcrenaud.gui.editor.assets.GuiFontSet
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.font.TextAlphabets
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.typewritermc.engine.paper.logger
import net.kyori.adventure.key.Key

/**
 * Builds the payloads of the web editor's asset, glyph and status requests, and holds the editor's custom images.
 *
 * It aggregates the data of a [ResourcePackRegistry] (the editor passes it a [PackView], never the live registry:
 * nothing here may call Bukkit) and formats it as the editor protocol's JSON.
 */
internal class EditorAssetBridgeService(
    private val customAssets: CustomAssetStore? = null,
    /** Keys of the text alphabets offered to the editor (the `GuiConfigEntry.textAlphabets` the packs really carry). */
    private val textAlphabets: () -> List<String> = ::availableTextAlphabets,
) {
    private val gson = Gson()

    /**
     * Per alphabet, the greatest `<gui_line>` ascent the server derives without dropping a bitmap
     * ([GuiFontSet.maxLineAscent]); an alphabet with no limit or not read yet is omitted (the editor checks nothing).
     * Reads the cache only: [availableTextAlphabets] has just (re)read the announced alphabets, so this never touches the disk.
     */
    private fun maxAscentsOf(alphabets: List<String>): JsonObject = JsonObject().apply {
        for (alphabet in alphabets) {
            val providers = TextAlphabets.cached(Key.key(alphabet))?.providers ?: continue
            GuiFontSet.maxLineAscent(providers)?.let { addProperty(alphabet, it) }
        }
    }

    private fun urlEncode(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8)

    /**
     * The full assets + glyph widths payload:
     * `{"assets":[{id,name,path,unicode,previewUrl,width?,height?,advance?}],"glyphWidths":{"65":5},"textAlphabets":[],
     * "textAlphabetMaxAscent":{},"textStyle":{"color":"#RRGGBB"}}`.
     *
     * Not carried over from the private editor: the glyph's `ascent` and `font`, which the public [btcrenaud.gui.resourcepack.GlyphInfo]
     * does not hold; the front falls back on its defaults when they are absent.
     */
    fun buildAssetPayload(registry: ResourcePackRegistry, buttonText: ButtonTextStyle = configuredButtonText()): String {
        val payload = JsonObject()
        val glyphsById = registry.getAllGlyphs().associateBy { it.id }

        val assetsArray = JsonArray()
        val listed = HashSet<String>()
        for (asset in registry.getAllAssets()) {
            listed += asset.id
            assetsArray.add(JsonObject().apply {
                addProperty("id", asset.id)
                addProperty("name", asset.name)
                addProperty("path", asset.path)
                addProperty("unicode", asset.unicode)
                // Query form, not a path: asset ids carry both ':' and '/' (e.g. "default:gui/icons/wing"), so folding
                // them into path segments made every nested id 404.
                addProperty("previewUrl", "/textures?id=${urlEncode(asset.id)}")
                glyphsById[asset.id]?.let { glyph ->
                    // `width`/`height` = the cell drawn; `advance` = the cursor advance (client contract).
                    addProperty("width", glyph.width)
                    addProperty("height", glyph.height)
                    glyph.advance?.let { addProperty("advance", it) }
                }
            })
        }
        // The images imported from the editor, which no pack provider lists: served from `/assets/custom/<name>`.
        for (file in customAssets?.listAssets().orEmpty()) {
            val name = file.fileName.toString().removeSuffix(".png")
            val id = "standalone:custom/$name"
            if (!listed.add(id)) continue
            assetsArray.add(JsonObject().apply {
                addProperty("id", id)
                addProperty("name", name)
                addProperty("path", "custom/$name.png")
                addProperty("unicode", "")
                addProperty("previewUrl", "/assets/custom/$name")
                addProperty("custom", true)
            })
        }
        payload.add("assets", assetsArray)

        payload.add("glyphWidths", glyphWidths(registry))

        // Alphabets of the text layers (`<gui_line>`), in configuration order: the first is the default.
        val alphabets = textAlphabets()
        payload.add("textAlphabets", JsonArray().apply { alphabets.forEach { add(it) } })
        payload.add("textAlphabetMaxAscent", maxAscentsOf(alphabets))

        // The default colour of an uncoloured text layer: the editor compiles and previews with it.
        payload.add("textStyle", JsonObject().apply { addProperty("color", "#%06X".format(buttonText.textRgb())) })

        return gson.toJson(payload)
    }

    /** Glyph widths as a flat JSON object (keys are code points as strings). */
    fun buildGlyphWidthsPayload(registry: ResourcePackRegistry): String = gson.toJson(glyphWidths(registry))

    private fun glyphWidths(registry: ResourcePackRegistry): JsonObject = JsonObject().apply {
        for ((codepoint, width) in registry.getAllGlyphWidths()) addProperty(codepoint.toString(), width)
    }

    /**
     * Provider information: `{"status":"ok"|"no_provider","providers":[{id,name,available,priority}],"activeProvider":...,
     * "glyphCount":n,"assetCount":n}`.
     */
    fun buildStatusPayload(registry: ResourcePackRegistry): String {
        val payload = JsonObject()
        payload.add("providers", JsonArray().apply {
            for (provider in registry.getAllProviders()) add(JsonObject().apply {
                addProperty("id", provider.providerId)
                addProperty("name", provider.displayName)
                addProperty("available", provider.isAvailable())
                addProperty("priority", provider.priority)
            })
        })
        val active = registry.getActiveProvider()
        if (active != null) {
            payload.addProperty("status", "ok")
            payload.addProperty("activeProvider", active.providerId)
        } else {
            payload.addProperty("status", "no_provider")
            payload.addProperty("activeProvider", "standalone")
        }
        payload.addProperty("glyphCount", registry.getAllGlyphs().size)
        payload.addProperty("assetCount", registry.getAllAssets().size)
        return gson.toJson(payload)
    }

    /** Raw PNG of a pack glyph by id, or null; reads the disk. */
    fun texture(registry: ResourcePackRegistry, id: String): ByteArray? = registry.getGlyphTexture(id)

    /** A stored custom image, or null; reads the disk. */
    fun customAsset(name: String): ByteArray? = customAssets?.getAsset(name)

    /** Outcome of an upload: HTTP status and JSON body. */
    class Upload(val status: Int, val json: String)

    /**
     * Stores the PNG [bytes] sent for custom image [name] (already checked against [CUSTOM_NAME] by the route).
     * `{"success":true,"name","id","previewUrl"}`, or `{"success":false,"code":"NOT_PNG"|...}` with the status of its cause.
     */
    fun storeCustomAsset(name: String, bytes: ByteArray, log: (String) -> Unit = {}): Upload {
        val store = customAssets ?: return Upload(501, failure("IO_ERROR"))
        return when (val result = store.store(name, bytes)) {
            is CustomAssetStore.Result.Stored -> {
                log("Stored custom asset ${result.safeName} (${result.storedBytes} bytes stored, ${bytes.size} received)")
                Upload(200, gson.toJson(JsonObject().apply {
                    addProperty("success", true)
                    addProperty("name", result.safeName)
                    // The id under which the asset is listed, not a separate form.
                    addProperty("id", "standalone:custom/${result.safeName}")
                    addProperty("previewUrl", "/assets/custom/${result.safeName}")
                }))
            }
            is CustomAssetStore.Result.Rejected -> {
                // The detail (a path, an exception) stays in the log; the client gets the code only.
                log("Rejected custom asset '${name.forLog()}': ${result.reason} (${result.detail.forLog()})")
                Upload(statusOf(result.reason), failure(result.reason.name))
            }
        }
    }

    /** Deletes a custom image. Payload `{name}`. `{"success":true|false}`. */
    fun handleDeleteAsset(data: String): String = try {
        val name = BoundedJson.parseObject(data).get("name")?.takeIf { it.isJsonPrimitive }?.asString
        when {
            name == null -> """{"success":false,"error":"Missing name"}"""
            !CUSTOM_NAME.matches(name) -> """{"success":false,"error":"Invalid name"}"""
            else -> """{"success":${customAssets?.deleteAsset(name) == true}}"""
        }
    } catch (failure: Exception) {
        val code = if (failure is IllegalArgumentException || failure is com.google.gson.JsonParseException) "badRequest" else "internal"
        logger.warning("[OmniGUI] Editor request 'deleteAsset' failed: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().forLog()}")
        """{"success":false,"error":"$code","message":"The image could not be deleted"}"""
    }

    /** `{"success":false,"error":<code>,"code":<code>}`: the same stable code in both fields the front reads. */
    private fun failure(code: String): String = gson.toJson(JsonObject().apply {
        addProperty("success", false)
        addProperty("error", code)
        addProperty("code", code)
    })

    private fun statusOf(reason: CustomAssetStore.Reason): Int = when (reason) {
        CustomAssetStore.Reason.TOO_LARGE -> 413
        CustomAssetStore.Reason.NOT_PNG -> 415
        CustomAssetStore.Reason.BAD_DIMENSIONS -> 422
        CustomAssetStore.Reason.INVALID_NAME -> 400
        CustomAssetStore.Reason.NAME_COLLISION -> 409
        CustomAssetStore.Reason.IO_ERROR -> 500
    }

    companion object {
        /** A custom image name as the route and `deleteAsset` accept it: what [CustomAssetStore.normalize] leaves unchanged. */
        val CUSTOM_NAME = Regex("[a-z0-9_-]{1,64}")
    }
}

/** The alphabets of the configuration that the CraftEngine packs really carry, in configuration order. */
internal fun availableTextAlphabets(): List<String> =
    TextAlphabets.configured().filter { TextAlphabets.find(it) != null }.map { it.asString() }
