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
    /** Where the audit lines go: the server log at info level. */
    private val audit: (String) -> Unit = { logger.info("[OmniGUI] $it") },
    /** The vanilla menu textures the server's pack replaces; [VanillaOverrides.absent] answers "nothing replaced". */
    private val vanilla: VanillaOverrides = VanillaOverrides.absent(),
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
        "fetchVanillaOverrides" to { _ -> vanilla.overridesJson() },
        // Test on a real player
        "fetchOnlinePlayers" to { _ -> inGame.listOnlinePlayers() },
    )

    /** Every request type served; `publish` and `testMenuInGame` are handled apart (see [execute]). */
    val requestTypes: Set<String> get() = handlers.keys + PUBLISH + TEST_IN_GAME

    private suspend fun <T> withView(block: (ResourcePackRegistry) -> T): T {
        val view = pack.view()
        return withContext(Dispatchers.IO) { block(view) }
    }

    /**
     * Opens the menu on the player the session is bound to, and on nobody else: a session opened with the long token
     * names no player and cannot test. A `playerId` in the payload must be that player.
     */
    private suspend fun testMenuInGame(data: String, caller: EditorCaller): String {
        val json = BoundedJson.parseObject(data)
        val entryId = json.get("entryId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val requested = json.get("playerId")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        if (entryId.isBlank()) return InGameTestService.failure("missingEntry", "entryId is required")
        val player = caller.playerId
            ?: return InGameTestService.failure(NOT_SESSION_OWNER, "A session opened with the token has no player to test on")
        if (requested.isNotBlank() && requested != player.toString()) {
            return InGameTestService.failure(NOT_SESSION_OWNER, "Only the player who opened the editor can be tested on")
        }
        return inGame.openMenu(entryId, player.toString())
    }

    /** One info line per write and per test: the request type, the entry it names, who asked, and how it ended. */
    private fun auditIfNeeded(type: String, payload: String, caller: EditorCaller, reply: String) {
        // Opening a menu is a read, unless it wrote the missing editorIds to staging.
        if (type == "fetchMenu") {
            val written = runCatching { BoundedJson.parseObject(unwrapData(reply)).get("editorIdsWritten")?.asInt }.getOrNull()
            if (written == null || written <= 0) return
            return auditLine("fetchMenu(editorId backfill)", payload, caller, reply)
        }
        if (type !in AUDITED) return
        auditLine(type, payload, caller, reply)
    }

    private fun auditLine(type: String, payload: String, caller: EditorCaller, reply: String) {
        val target = runCatching {
            val json = BoundedJson.parseObject(payload)
            fun JsonObject.text(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString
            json.text("entryId") ?: json.getAsJsonObject("menuData")?.text("id") ?: json.text("name")
        }.getOrNull()
        val result = if (isSuccess(unwrapData(reply))) "ok" else "refused"
        audit("Editor audit: $type entry=${target?.forLog() ?: "-"} by=${caller.auditName} result=$result")
    }

    private fun unwrapData(envelope: String): String = runCatching {
        BoundedJson.parseObject(envelope).get("data")?.toString()
    }.getOrNull().orEmpty()

    /** After an image was added or deleted: pushes the new asset list to every open editor (a second tab never saw it otherwise). */
    suspend fun announceAssetChange() {
        hub.broadcast("guiAssetsUpdate", withView { assetBridge.buildAssetPayload(it) })
    }

    private suspend fun announceIfSuccess(result: String) {
        if (isSuccess(result)) announceAssetChange()
    }

    /**
     * One request: its reply, whether that reply is a `publish` released by the host stopping, and the request type and
     * payload when the envelope was readable (for the audit line).
     */
    private class Outcome(
        val reply: String,
        val releasedByReload: Boolean = false,
        val type: String? = null,
        val payload: String = "{}",
    )

    /**
     * Handles one raw text frame for [caller] and returns the JSON response envelope. Never throws for what a client
     * sent. Writes and tests leave an audit line.
     */
    suspend fun dispatch(raw: String, caller: EditorCaller = EditorCaller.TOKEN): String = execute(raw, caller).reply

    /**
     * Like [dispatch], and hands the reply to [send] itself, so the gate knows when a released `publish` has really been
     * written: the host cannot stop before that (see [ReloadGate]).
     */
    suspend fun handle(raw: String, caller: EditorCaller, send: suspend (String) -> Unit) {
        val outcome = execute(raw, caller)
        try {
            send(outcome.reply)
        } finally {
            if (outcome.releasedByReload) gate.delivered()
        }
    }

    private suspend fun execute(raw: String, caller: EditorCaller): Outcome {
        val outcome = route(raw, caller)
        // A publish is audited BEFORE it runs: once it returns, the extension may be unloaded (see handlePublish).
        outcome.type?.takeIf { it != PUBLISH }?.let { type -> auditIfNeeded(type, outcome.payload, caller, outcome.reply) }
        return outcome
    }

    private suspend fun route(raw: String, caller: EditorCaller): Outcome {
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
            audit("Editor audit: $PUBLISH entry=- by=${caller.auditName} result=requested")
            return try {
                val published = entryBridge.handlePublish(gate)
                Outcome(successEnvelope(id, published.json), published.releasedByReload, type)
            } catch (failure: Throwable) {
                Outcome(failed(id, type, failure), type = type)
            }
        }

        val payload = envelope.get("payload")?.toString() ?: "{}"
        val handler: suspend (String) -> String = when (type) {
            TEST_IN_GAME -> { data -> testMenuInGame(data, caller) }
            else -> handlers[type] ?: return Outcome(errorEnvelope(id, "Unknown request type: ${type.take(MAX_ECHO)}"))
        }
        return try {
            Outcome(successEnvelope(id, handler(payload)), type = type, payload = payload)
        } catch (failure: Throwable) {
            Outcome(failed(id, type, failure), type = type, payload = payload)
        }
    }

    /** Cancellation goes on; anything else becomes an error envelope whose detail stays in the log. */
    private fun failed(id: String, type: String, failure: Throwable): String {
        if (failure is CancellationException) throw failure
        if (failure is VirtualMachineError && failure !is StackOverflowError) throw failure
        logger.warning("[OmniGUI] Editor request '${type.forLog()}' failed: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().forLog()}")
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
        const val TEST_IN_GAME = "testMenuInGame"

        /** `testMenuInGame` from a token session, or aimed at another player than the session's own (the front's code). */
        const val NOT_SESSION_OWNER = "not_session_owner"

        /** The requests that change something, or act on a player: each leaves an audit line. */
        private val AUDITED = setOf(
            "createMenu", "updateMenu", "patchMenu", "deleteMenu", "migrateMenu", PUBLISH, "deleteAsset", TEST_IN_GAME,
        )

        /** What of a client's own text an error echoes back: an envelope must stay small whatever it was sent. */
        private const val MAX_ECHO = 128

        /** True for a bridge reply `{"success":true,...}`; anything else (an error, unreadable JSON) is a failure. */
        fun isSuccess(result: String): Boolean = runCatching {
            BoundedJson.parseObject(result).get("success")?.asBoolean == true
        }.getOrDefault(false)
    }
}
