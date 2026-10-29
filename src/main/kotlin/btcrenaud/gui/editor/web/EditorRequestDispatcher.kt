package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.ResourcePackRegistry
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Routes the editor's WebSocket requests to the bridge services.
 *
 * Protocol (one WebSocket, text frames of at most [EditorHost.MAX_MESSAGE_BYTES]):
 *
 * Request:  `{"id":"<correlation-id>","type":"<request-type>","payload":{...}}`
 * Response: `{"id":"<correlation-id>","ok":true,"data":{...}}` or `{"id":"<correlation-id>","ok":false,"error":"..."}`
 * Push:     `{"event":"<event-name>","data":{...}}` (see [EditorSessionHub])
 *
 * The request types are those of the former Socket.IO events, so the bridge services are reused. Not carried over:
 * `exportPack` (the pack is built by the extension itself), `fetchPerfStats`, and `uploadAsset`, which moved out of the
 * socket to `POST /api/assets/custom/{id}` (an image does not belong in a text frame: see [EditorHost]).
 *
 * [dispatch] never throws on what a client sends: malformed JSON, a document nested too deeply, a missing or unknown
 * type, a failing handler all end in an error envelope. The detail of a failure goes to the log, never to the client.
 */
internal class EditorRequestDispatcher(
    private val pack: PackView,
    private val entryBridge: EntryBridgeService,
    private val assetBridge: EditorAssetBridgeService,
    private val vocabulary: EditorVocabularyService,
    private val inGame: InGameTest,
    private val hub: EditorSessionHub,
    /** Lets a `publish` reply before the host stops; [EditorHost.close] announces on it. */
    val gate: ReloadGate = ReloadGate(),
) {

    private val handlers: Map<String, suspend (String) -> String> = mapOf(
        // Assets
        "fetchGuiAssets" to { _ -> withView { assetBridge.buildAssetPayload(it) } },
        "fetchGlyphWidths" to { _ -> withView { assetBridge.buildGlyphWidthsPayload(it) } },
        "fetchStatus" to { _ -> withView { assetBridge.buildStatusPayload(it) } },
        "deleteAsset" to { data -> withContext(Dispatchers.IO) { assetBridge.handleDeleteAsset(data) }.also { announceIfSuccess(it) } },
        // Menu CRUD
        "fetchMenuList" to { _ -> entryBridge.handleFetchMenuList() },
        "createMenu" to entryBridge::handleCreateMenu,
        "updateMenu" to entryBridge::handleUpdateMenu,
        "patchMenu" to entryBridge::handlePatchMenu,
        "deleteMenu" to entryBridge::handleDeleteMenu,
        // Entry types
        "fetchEntryTypes" to { _ -> entryBridge.handleFetchEntryTypes() },
        "fetchEntrySchemas" to entryBridge::handleFetchEntrySchemas,
        "fetchEntriesByType" to entryBridge::handleFetchEntriesByType,
        "fetchAllEntries" to entryBridge::handleFetchAllEntries,
        // Closed sets served to the front to replace free text
        "fetchVocabulary" to { _ -> vocabulary.handleFetchVocabulary() },
        // States and the unified model (editor V2)
        "fetchMenuStates" to entryBridge::handleFetchMenuStates,
        "fetchMenu" to entryBridge::handleFetchMenu,
        "migrateMenu" to entryBridge::handleMigrateMenu,
        "fetchButtonTypes" to entryBridge::handleFetchButtonTypes,
        "fetchVanillaOverrides" to { _ -> entryBridge.handleFetchVanillaOverrides() },
        // Test on a real player
        "fetchOnlinePlayers" to { _ -> inGame.listOnlinePlayers() },
        "testMenuInGame" to this::testMenuInGame,
    )

    /** Every request type served; `publish` is handled apart (see [execute]). */
    val requestTypes: Set<String> get() = handlers.keys + PUBLISH

    private suspend fun <T> withView(block: (ResourcePackRegistry) -> T): T {
        val view = pack.view()
        return withContext(Dispatchers.IO) { block(view) }
    }

    private suspend fun testMenuInGame(data: String): String {
        val json = BoundedJson.parseObject(data)
        val entryId = json.get("entryId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val playerId = json.get("playerId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        if (entryId.isBlank() || playerId.isBlank()) return InGameTestService.failure("entryId and playerId are required")
        return inGame.openMenu(entryId, playerId)
    }

    /** After an image was added or deleted: pushes the new asset list to every open editor (a second tab never saw it otherwise). */
    suspend fun announceAssetChange() {
        hub.broadcast("guiAssetsUpdate", withView { assetBridge.buildAssetPayload(it) })
    }

    private suspend fun announceIfSuccess(result: String) {
        if (isSuccess(result)) announceAssetChange()
    }

    /** One request: its reply, and whether that reply is a `publish` released by the host stopping. */
    private class Outcome(val reply: String, val releasedByReload: Boolean = false)

    /** Handles one raw text frame and returns the JSON response envelope. Never throws for what a client sent. */
    suspend fun dispatch(raw: String): String = execute(raw).reply

    /**
     * Like [dispatch], and hands the reply to [send] itself, so the gate knows when a released `publish` has really been
     * written: the host cannot stop before that (see [ReloadGate]).
     */
    suspend fun handle(raw: String, send: suspend (String) -> Unit) {
        val outcome = execute(raw)
        try {
            send(outcome.reply)
        } finally {
            if (outcome.releasedByReload) gate.delivered()
        }
    }

    private suspend fun execute(raw: String): Outcome {
        val envelope = try {
            BoundedJson.parseObject(raw)
        } catch (_: JsonTooDeepException) {
            return Outcome(errorEnvelope("", "Request nested too deeply"))
        } catch (_: Exception) {
            return Outcome(errorEnvelope("", "Malformed JSON request"))
        }

        val id = envelope.get("id")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty().take(MAX_ECHO)
        val type = envelope.get("type")?.takeIf { it.isJsonPrimitive }?.asString
            ?: return Outcome(errorEnvelope(id, "Missing request type"))

        if (type == PUBLISH) {
            return try {
                val published = entryBridge.handlePublish(gate)
                Outcome(successEnvelope(id, published.json), published.releasedByReload)
            } catch (failure: Throwable) {
                Outcome(failed(id, type, failure))
            }
        }

        val handler = handlers[type] ?: return Outcome(errorEnvelope(id, "Unknown request type: ${type.take(MAX_ECHO)}"))
        val payload = envelope.get("payload")?.toString() ?: "{}"
        return try {
            Outcome(successEnvelope(id, handler(payload)))
        } catch (failure: Throwable) {
            Outcome(failed(id, type, failure))
        }
    }

    /** Cancellation goes on; anything else becomes an error envelope whose detail stays in the log. */
    private fun failed(id: String, type: String, failure: Throwable): String {
        if (failure is CancellationException) throw failure
        if (failure is VirtualMachineError && failure !is StackOverflowError) throw failure
        logger.warning("[OmniGUI] Editor request '${type.take(MAX_ECHO)}' failed: ${failure.javaClass.simpleName}: ${failure.message}")
        return errorEnvelope(id, "Internal error")
    }

    /** Wraps a bridge JSON payload (already a valid JSON document) in a response envelope. */
    private fun successEnvelope(id: String, data: String): String = JsonObject().apply {
        addProperty("id", id)
        addProperty("ok", true)
        // A bridge that returned a non-JSON string ships it as a plain string value.
        add("data", runCatching { BoundedJson.parse(data) }.getOrElse { JsonPrimitive(data) })
    }.toString()

    private fun errorEnvelope(id: String, message: String): String =
        """{"id":"${id.escapeJson()}","ok":false,"error":"${message.escapeJson()}"}"""

    internal companion object {
        const val PUBLISH = "publish"

        /** What of a client's own text an error echoes back: an envelope must stay small whatever it was sent. */
        private const val MAX_ECHO = 128

        /** True for a bridge reply `{"success":true,...}`; anything else (an error, unreadable JSON) is a failure. */
        fun isSuccess(result: String): Boolean = runCatching {
            BoundedJson.parseObject(result).get("success")?.asBoolean == true
        }.getOrDefault(false)
    }
}
