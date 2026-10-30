package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.assets.CustomAssetStore
import btcrenaud.gui.editor.assets.PngHeader
import btcrenaud.gui.resourcepack.reader.PackItemId
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.defaultForFilePath
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.core.readText
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.net.JarURLConnection
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * The web editor host (L5 T6, T7): Ktor CIO, relocated in the jar, bound to [EditorSettings.bind]. It serves the editor
 * front, opens sessions from a one-time link code or the long token, and carries the editor WebSocket (requests of at
 * most [MAX_MESSAGE_BYTES], routed by [EditorRequestDispatcher]). Routes: `GET /api/health`, `POST|DELETE /api/session`,
 * `GET /ws`, `GET /textures?id=`, `GET /assets/custom/{name}`, `GET /materials/{id}.png`, `GET /item-textures?id=`,
 * `GET /vanilla-textures?path=`, `POST /api/assets/custom/{id}` (the six last ones need the session cookie, checked in their handler), and the static files of `omnigui-editor/` in the jar (a minimal page
 * when the front is not bundled). Nothing else: no debug route, no pack, no `/gui-config.js`.
 *
 * Every request first passes the guards (see [RequestGuards]): POST, DELETE and WebSocket upgrades hold a permit
 * (at most [maxInFlightPerGroup] body-reading ones per address group, [maxInFlight] overall, else 503; statics and
 * `/api/health` hold none), `Host`
 * allowlist (421), `Origin` on POST, DELETE and any WebSocket upgrade whatever its path (403),
 * [EditorNames.REQUEST_HEADER] on POST and DELETE (403), the session cookie on any WebSocket upgrade (403, before the
 * upgrade), and a canonical path (404, see [RequestGuards.isCanonicalPath]). Every answer carries the CSP and `nosniff`.
 *
 * No Bukkit API is called here: Ktor threads never touch the server. [close] releases the port within
 * [STOP_TIMEOUT_MILLIS]; sessions die with the instance.
 */
internal class EditorHost(
    private val settings: EditorSettings,
    private val sessions: EditorSessions = EditorSessions(),
    private val limiter: SessionRateLimiter = SessionRateLimiter(),
    /** Where the static front is read from at [start] (`omnigui-editor/…`); the extension's own class loader in production. */
    private val webRoot: ClassLoader = EditorHost::class.java.classLoader,
    /** Requests handled at once, open WebSocket upgrades included; beyond, 503. */
    private val maxInFlight: Int = MAX_IN_FLIGHT_REQUESTS,
    /** State-changing requests handled at once for one address group; beyond, 503. */
    private val maxInFlightPerGroup: Int = MAX_IN_FLIGHT_PER_GROUP,
    /** What the socket, the textures, the custom images and the upload route are served from. */
    private val api: EditorApi,
    /** `GET /item-textures` lookups running at once for one session, and as many `GET /vanilla-textures` ones, counted apart; beyond, 429. */
    private val maxItemTexturesPerSession: Int = MAX_ITEM_TEXTURES_PER_SESSION,
) : AutoCloseable {

    private val guards = RequestGuards(settings.allowedHostNames, settings.publicBase)
    private val openSockets = AtomicInteger()
    private val inFlight = Semaphore(maxInFlight)
    private val inFlightByGroup = ConcurrentHashMap<String, Int>()
    private val itemLookups = SessionCeiling(maxItemTexturesPerSession)
    private val vanillaLookups = SessionCeiling(maxItemTexturesPerSession)
    private var server: ApplicationEngine? = null

    /** What `/api/health` announces: the fixed ones, plus the icons of Typewriter and of the pack plugins only when their source was found. */
    private val capabilities = CAPABILITIES +
        listOfNotNull(
            EditorNames.CAPABILITY_ICONS_TYPEWRITER.takeIf { api.icons.available },
            EditorNames.CAPABILITY_ICONS_PACK_ITEMS.takeIf { api.packItems.available },
        )

    /**
     * Reads the front, binds and starts serving; throws when the address cannot be bound (the caller reports it). On
     * failure the engine is stopped, so no Ktor shutdown hook keeps this class loader alive after a reload.
     */
    @Synchronized
    fun start() {
        check(server == null) { "already started" }
        val front = loadFront(webRoot)
        val engine = embeddedServer(
            CIO,
            port = settings.port,
            host = settings.bind,
            configure = { connectionIdleTimeoutSeconds = IDLE_TIMEOUT_SECONDS },
        ) { module(front) }
        try {
            engine.start(wait = false)
        } catch (failure: Exception) {
            runCatching { engine.stop(gracePeriodMillis = 0, timeoutMillis = STOP_TIMEOUT_MILLIS) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        server = engine
    }

    /** Stops serving and releases the port; idempotent. Open WebSockets are cut, sessions are lost. */
    @Synchronized
    override fun close() {
        // A publish in progress is answered, and its reply written, BEFORE the sockets are cut (Typewriter's publish
        // reloads the plugin, which ends up here before publish() returns).
        api.dispatcher.gate.announceAndAwaitDelivery(REPLY_DELIVERY_TIMEOUT_MILLIS)
        api.hub.shutdown()
        server?.stop(gracePeriodMillis = 0, timeoutMillis = STOP_TIMEOUT_MILLIS)
        server = null
    }

    /**
     * The one-time link `<public-url>/#code=<code>`. The code travels in the fragment, which a browser never sends:
     * it reaches no proxy log and no Referer, and a link-preview robot that GETs the URL cannot consume it.
     */
    fun issueLink(playerId: UUID? = null): String =
        "${settings.publicBase}/#${EditorNames.LINK_CODE_KEY}=${sessions.issueCode(playerId)}"

    /**
     * Who the session of [sessionId] acts for, once its player was checked to still hold the editor permission. An
     * invalid session, or a player online without the permission (whose session is closed here), is refused as REVOKED.
     */
    private suspend fun admit(sessionId: String?): Admission {
        val caller = sessions.callerOf(sessionId) ?: return Admission.Refused(EditorAccess.Verdict.REVOKED)
        val player = caller.playerId ?: return Admission.Admitted(caller)
        // REVOKED and UNKNOWN are never kept: REVOKED closes the session, UNKNOWN must be asked again.
        val verdict = sessions.rememberedVerdict(sessionId) ?: api.access.check(player).also {
            if (it == EditorAccess.Verdict.GRANTED || it == EditorAccess.Verdict.OWNER_OFFLINE) {
                sessions.rememberVerdict(sessionId, it, EditorAccess.VERDICT_LIFETIME_MILLIS)
            }
        }
        return when (verdict) {
            EditorAccess.Verdict.GRANTED -> Admission.Admitted(caller)
            EditorAccess.Verdict.REVOKED -> {
                sessions.close(sessionId)
                Admission.Refused(verdict)
            }
            EditorAccess.Verdict.UNKNOWN, EditorAccess.Verdict.OWNER_OFFLINE -> Admission.Refused(verdict)
        }
    }

    private sealed interface Admission {
        data class Admitted(val caller: EditorCaller) : Admission

        /**
         * [verdict] REVOKED: no session (any more); UNKNOWN (the server did not answer) and OWNER_OFFLINE: this request is
         * refused, the session is kept.
         */
        data class Refused(val verdict: EditorAccess.Verdict) : Admission
    }

    /**
     * The caller of an HTTP route, or null once the refusal was answered: 401 without a session, 503 when unknown, 503
     * `{"code":"ownerOffline"}` while the player of the session is offline.
     */
    private suspend fun admitted(call: ApplicationCall): EditorCaller? = when (val admission = admit(call.sessionId())) {
        is Admission.Admitted -> admission.caller
        is Admission.Refused -> {
            when (admission.verdict) {
                EditorAccess.Verdict.OWNER_OFFLINE -> call.respondCode(HttpStatusCode.ServiceUnavailable, OWNER_OFFLINE)
                EditorAccess.Verdict.UNKNOWN -> call.respondError(HttpStatusCode.ServiceUnavailable)
                else -> call.respondError(HttpStatusCode.Unauthorized)
            }
            null
        }
    }

    private fun Application.module(front: Map<String, ByteArray>) {
        install(WebSockets) {
            maxFrameSize = MAX_MESSAGE_BYTES.toLong()
            pingPeriodMillis = PING_PERIOD_MILLIS
            timeoutMillis = SOCKET_TIMEOUT_MILLIS
        }
        intercept(ApplicationCallPipeline.Plugins) {
            RequestGuards.SECURITY_HEADERS.forEach { (name, value) -> call.response.header(name, value) }
            // Only what can wait on the client holds a permit; statics and /api/health answer from memory.
            val permit = if (holdsPermit(call)) acquire(call) ?: run {
                call.respondError(HttpStatusCode.ServiceUnavailable)
                return@intercept finish()
            } else null
            try {
                val refused = rejection(call)
                if (refused != null) {
                    call.respondError(refused)
                    return@intercept finish()
                }
                proceed()
            } finally {
                permit?.release()
            }
        }
        routing {
            get(HEALTH_PATH) {
                call.response.header(HttpHeaders.CacheControl, NO_STORE)
                call.respondText(health(sessions.isValid(call.sessionId()), capabilities).toString(), ContentType.Application.Json)
            }
            post(SESSION_PATH) { openSession(call) }
            delete(SESSION_PATH) {
                sessions.close(call.sessionId())
                // Another tab of this browser may hold a socket on this session: it learns now, not at its next request.
                api.hub.closeSession(call.sessionId())
                call.response.header(HttpHeaders.CacheControl, NO_STORE)
                call.response.header(HttpHeaders.SetCookie, sessionCookie("", maxAgeSeconds = 0))
                call.respondText("", status = HttpStatusCode.NoContent)
            }
            webSocket(SOCKET_PATH) {
                val sessionId = call.sessionId()
                // Second line behind the interceptor: no route change may ever open a socket without both checks.
                if (!sessions.isValid(sessionId) || !guards.isOriginAllowed(call.request.headers[HttpHeaders.Origin], call.request.headers[HttpHeaders.Host])) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "not authorized"))
                    return@webSocket
                }
                if (openSockets.incrementAndGet() > MAX_SOCKETS) {
                    openSockets.decrementAndGet()
                    close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "too many editor connections"))
                    return@webSocket
                }
                val socketId = api.hub.register(this, sessionId)
                try {
                    for (frame in incoming) {
                        if (frame !is Frame.Text) continue
                        // A session closed (DELETE), expired, or whose player lost the permission ends the socket at its
                        // next request; a permission the server could not check in time ends it too, the session kept.
                        val caller = when (val admission = admit(sessionId)) {
                            is Admission.Admitted -> admission.caller
                            is Admission.Refused -> {
                                // 1013 keeps the session (try again later), 1008 means it is gone.
                                if (admission.verdict == EditorAccess.Verdict.UNKNOWN) {
                                    close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "permission check timed out"))
                                } else if (admission.verdict == EditorAccess.Verdict.OWNER_OFFLINE) {
                                    close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, OWNER_OFFLINE))
                                } else {
                                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, EditorSessionHub.SESSION_CLOSED))
                                }
                                break
                            }
                        }
                        // Ktor hands over a fragmented message whole, and cuts it at MAX_MESSAGE_BYTES (1009) while it
                        // is being assembled; a fragment that still says "more to come" is never read as text.
                        if (!frame.fin) {
                            close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "fragmented message"))
                            break
                        }
                        val text = try {
                            frame.readText()
                        } catch (_: CharacterCodingException) {
                            close(CloseReason(CloseReason.Codes.NOT_CONSISTENT, "not UTF-8"))
                            break
                        }
                        api.dispatcher.handle(text, caller) { reply ->
                            send(Frame.Text(reply))
                            flush()
                        }
                    }
                } finally {
                    api.hub.unregister(socketId)
                    openSockets.decrementAndGet()
                }
            }
            get(TEXTURES_PATH) { serveTexture(call) }
            get("$CUSTOM_ASSETS_PATH/{name}") { serveCustomAsset(call) }
            get("$MATERIALS_PATH/{file}") { serveMaterialIcon(call) }
            get(ITEM_TEXTURES_PATH) { serveItemTexture(call) }
            get(VANILLA_TEXTURES_PATH) { serveVanillaTexture(call) }
            post("$UPLOAD_PATH/{id}") { uploadCustomAsset(call) }
            get("{path...}") { serveStatic(call, front) }
        }
    }

    private fun ApplicationCall.changesState(): Boolean = request.httpMethod.let { it == HttpMethod.Post || it == HttpMethod.Delete }

    /** By header, not by path: the router may map other spellings of the path to the socket handler. */
    private fun ApplicationCall.opensSocket(): Boolean =
        request.headers.getAll(HttpHeaders.Upgrade).orEmpty().any { it.contains(WEBSOCKET, ignoreCase = true) }

    private fun holdsPermit(call: ApplicationCall): Boolean = call.changesState() || call.opensSocket()

    /**
     * A permit for a request that may wait on its client, or null when a ceiling is reached: first [maxInFlightPerGroup]
     * body-reading requests per address group, then [maxInFlight] overall. A group that stalls its own requests cannot
     * take the permits of the others. An upgrade is not counted per group: it is refused at once without a valid
     * cookie, and at most [MAX_SOCKETS] valid ones stay open.
     */
    private fun acquire(call: ApplicationCall): Permit? {
        val group = if (call.changesState()) SessionRateLimiter.groupOf(call.request.local.remoteAddress) else null
        if (group != null && !enterGroup(group)) return null
        if (!inFlight.tryAcquire()) {
            group?.let(::leaveGroup)
            return null
        }
        return Permit(group)
    }

    private fun enterGroup(group: String): Boolean {
        var admitted = false
        inFlightByGroup.compute(group) { _, running ->
            val count = running ?: 0
            if (count < maxInFlightPerGroup) {
                admitted = true
                count + 1
            } else {
                count
            }
        }
        return admitted
    }

    private fun leaveGroup(group: String) {
        inFlightByGroup.compute(group) { _, running -> if (running == null || running <= 1) null else running - 1 }
    }

    private inner class Permit(private val group: String?) {
        fun release() {
            inFlight.release()
            group?.let(::leaveGroup)
        }
    }

    /** The status that refuses [call] before any route, or null when it may go on. */
    private fun rejection(call: ApplicationCall): HttpStatusCode? {
        val request = call.request
        val host = request.headers[HttpHeaders.Host]
        if (!guards.isHostAllowed(host)) return MISDIRECTED_REQUEST
        val changesState = call.changesState()
        val opensSocket = call.opensSocket()
        if ((changesState || opensSocket) && !guards.isOriginAllowed(request.headers[HttpHeaders.Origin], host)) return HttpStatusCode.Forbidden
        if (changesState && request.headers[EditorNames.REQUEST_HEADER] != REQUEST_HEADER_VALUE) return HttpStatusCode.Forbidden
        if (opensSocket && !sessions.isValid(call.sessionId())) return HttpStatusCode.Forbidden
        if (!RequestGuards.isCanonicalPath(request.path())) return HttpStatusCode.NotFound
        return null
    }

    private suspend fun openSession(call: ApplicationCall) {
        call.response.header(HttpHeaders.CacheControl, NO_STORE)
        val body = when (val read = withTimeoutOrNull(BODY_TIMEOUT_MILLIS) { readBounded(call) }) {
            null -> return call.respondError(HttpStatusCode.RequestTimeout)
            Body.TooLarge -> return call.respondError(HttpStatusCode.PayloadTooLarge)
            is Body.Text -> read.value
        }
        val credentials = credentials(body) ?: return call.respondError(HttpStatusCode.BadRequest)
        val sessionId = when (credentials) {
            is Credentials.Code -> sessions.redeemCode(credentials.value)
            is Credentials.Token -> {
                val group = SessionRateLimiter.groupOf(call.request.local.remoteAddress)
                when (limiter.attempt(group) { settings.token.matches(credentials.value) }) {
                    SessionRateLimiter.Outcome.ACCEPTED -> sessions.open()
                    SessionRateLimiter.Outcome.REFUSED -> null
                    SessionRateLimiter.Outcome.LIMITED -> return call.respondError(HttpStatusCode.TooManyRequests)
                }
            }
        } ?: return call.respondError(HttpStatusCode.Unauthorized)
        call.response.header(HttpHeaders.SetCookie, sessionCookie(sessionId, EditorSessions.SESSION_LIFETIME_SECONDS))
        call.respondText(health(authenticated = true, capabilities).toString(), ContentType.Application.Json)
    }

    private suspend fun readBounded(call: ApplicationCall): Body {
        val declared = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declared != null && declared > MAX_SESSION_BODY_BYTES) return Body.TooLarge
        val packet = call.receiveChannel().readRemaining(MAX_SESSION_BODY_BYTES + 1L)
        if (packet.remaining > MAX_SESSION_BODY_BYTES) {
            packet.release()
            return Body.TooLarge
        }
        return Body.Text(packet.readText())
    }

    // The session cookie of these GET routes is checked HERE, in the handler, never by comparing the path in the
    // interceptor: the router may map other spellings of a path to a handler, the handler is what really runs.

    /** `GET /textures?id=<asset id>`: the PNG of a pack glyph, for the editor's previews. */
    private suspend fun serveTexture(call: ApplicationCall) {
        admitted(call) ?: return
        if (fromForeignOrigin(call)) return call.respondError(HttpStatusCode.Forbidden)
        val id = call.request.queryParameters["id"]
        // Validated before anything is looked up: no provider and no file is asked about an id that cannot be one.
        if (id == null || !TEXTURE_ID.matches(id) || ".." in id) return call.respondError(HttpStatusCode.NotFound)
        val png = api.texture(id) ?: return call.respondError(HttpStatusCode.NotFound)
        respondImage(call, png)
    }

    /** `GET /assets/custom/<name>`: the PNG of a custom image imported from the editor. */
    private suspend fun serveCustomAsset(call: ApplicationCall) {
        admitted(call) ?: return
        if (fromForeignOrigin(call)) return call.respondError(HttpStatusCode.Forbidden)
        val name = call.parameters["name"]
        if (name == null || !EditorAssetBridgeService.CUSTOM_NAME.matches(name)) return call.respondError(HttpStatusCode.NotFound)
        val png = api.customAsset(name) ?: return call.respondError(HttpStatusCode.NotFound)
        respondImage(call, png)
    }

    /**
     * `GET /materials/<id>.png`: a vanilla material icon read from Typewriter's own jar (see [TypewriterIcons]). Nothing
     * is looked up for a name that is not `[a-z0-9_]{1,64}.png`, and no listing exists; when the probe failed every
     * name is a 404.
     */
    private suspend fun serveMaterialIcon(call: ApplicationCall) {
        admitted(call) ?: return
        if (fromForeignOrigin(call)) return call.respondError(HttpStatusCode.Forbidden)
        val file = call.parameters["file"]
        val id = file?.takeIf { it.endsWith(ICON_SUFFIX) }?.removeSuffix(ICON_SUFFIX)?.let(MaterialIconId::parse)
            ?: return call.respondError(HttpStatusCode.NotFound)
        val png = api.materialIcon(id) ?: return call.respondError(HttpStatusCode.NotFound)
        respondImage(call, png, ICON_CACHE_CONTROL)
    }

    /**
     * `GET /item-textures?id=<namespace:path>`: the flat icon of a custom item of CraftEngine, Nexo or ItemsAdder (see
     * [PackItemIcons]). The id is parsed to a [PackItemId] BEFORE any reader is asked, so a hostile id (`..`, capitals,
     * a path, a query string) is a 404 that reaches no plugin and no file; there is no listing. Without a reader every
     * id is a 404. An unknown id costs global-region tasks and archive reads, so a session has at most
     * [maxItemTexturesPerSession] lookups running at once; the next one is a 429 (a lookup finishing frees its place).
     */
    private suspend fun serveItemTexture(call: ApplicationCall) {
        admitted(call) ?: return
        if (fromForeignOrigin(call)) return call.respondError(HttpStatusCode.Forbidden)
        val id = PackItemId.parse(call.request.queryParameters["id"]) ?: return call.respondError(HttpStatusCode.NotFound)
        val session = call.sessionId() ?: return call.respondError(HttpStatusCode.Unauthorized)
        // An answer already in memory costs nothing: only a lookup that will ask the plugin and the disk holds a place.
        val held = !api.packItems.isCached(id)
        if (held && !itemLookups.enter(session)) return call.respondError(HttpStatusCode.TooManyRequests)
        val png = try {
            api.itemTexture(id)
        } finally {
            if (held) itemLookups.leave(session)
        } ?: return call.respondError(HttpStatusCode.NotFound)
        respondImage(call, png)
    }

    /**
     * `GET /vanilla-textures?path=<path>`: the PNG the server's pack puts in place of a vanilla menu texture (see
     * [VanillaOverrides]). `path` must be one of the fixed paths [VanillaOverrides.PATH_BY_KEY] hands out (compared whole,
     * nothing is resolved from it), else 404; a path the pack does not replace is a 404 too, and the editor then keeps the
     * texture of its own fallback. Same per-session ceiling as [serveItemTexture] ([maxItemTexturesPerSession] lookups at
     * once, the next is a 429), counted apart: the menu background must not be refused because icons are loading.
     */
    private suspend fun serveVanillaTexture(call: ApplicationCall) {
        admitted(call) ?: return
        if (fromForeignOrigin(call)) return call.respondError(HttpStatusCode.Forbidden)
        val path = call.request.queryParameters["path"]?.takeIf(VanillaOverrides::isAllowed) ?: return call.respondError(HttpStatusCode.NotFound)
        val session = call.sessionId() ?: return call.respondError(HttpStatusCode.Unauthorized)
        if (!vanillaLookups.enter(session)) return call.respondError(HttpStatusCode.TooManyRequests)
        val png = try {
            api.vanillaTexture(path)
        } finally {
            vanillaLookups.leave(session)
        } ?: return call.respondError(HttpStatusCode.NotFound)
        respondImage(call, png)
    }

    /** Lookups running at once per session, at most [max]; one instance per route, so a page of item icons cannot starve the menu background. */
    private class SessionCeiling(private val max: Int) {
        private val bySession = ConcurrentHashMap<String, Int>()

        fun enter(session: String): Boolean {
            var granted = false
            bySession.compute(session) { _, running ->
                val now = running ?: 0
                if (now >= max) running else { granted = true; now + 1 }
            }
            return granted
        }

        fun leave(session: String) {
            bySession.compute(session) { _, running -> if (running == null || running <= 1) null else running - 1 }
        }
    }

    /**
     * A GET of the front's own origin carries no `Origin` (an `<img>` or a same-origin `fetch` does not send one), so an
     * `Origin` that is not ours can only be another page asking: refused, whatever cookie it carries.
     */
    private fun fromForeignOrigin(call: ApplicationCall): Boolean {
        val origin = call.request.headers[HttpHeaders.Origin] ?: return false
        return !guards.isOriginAllowed(origin, call.request.headers[HttpHeaders.Host])
    }

    /** Private to this browser: an authenticated image must not sit in a shared cache. */
    private suspend fun respondImage(call: ApplicationCall, png: ByteArray, cacheControl: String = IMAGE_CACHE_CONTROL) {
        call.response.header(HttpHeaders.CacheControl, cacheControl)
        call.respondBytes(png, ContentType.Image.PNG)
    }

    /**
     * `POST /api/assets/custom/<id>`, body = the raw PNG (`Content-Type: image/png`; no multipart, no base64). Needs the
     * session cookie, the own `Origin` and [EditorNames.REQUEST_HEADER] (the guards), and `id` of `[a-z0-9_]{1,64}`.
     * The image is judged on its first bytes (signature, IHDR, at most 1024 x 1024) BEFORE the rest is read, and the
     * rest is read at most up to 5 MiB: nothing is decoded. Answers `200 {"success":true,"name","id","previewUrl"}` or
     * `{"success":false,"code":...}` with 400 (id), 401 (no session), 408 (too slow), 409 (name taken), 413 (over 5 MiB),
     * 415 (not a PNG), 422 (over 1024 x 1024).
     */
    private suspend fun uploadCustomAsset(call: ApplicationCall) {
        call.response.header(HttpHeaders.CacheControl, NO_STORE)
        // Cookie first: a client without a session never makes the host read a byte of its body.
        val caller = admitted(call) ?: return
        val id = call.parameters["id"]
        if (id == null || !UPLOAD_ID.matches(id)) return call.respondCode(HttpStatusCode.BadRequest, "INVALID_NAME")
        val declared = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declared != null && declared > MAX_UPLOAD_BYTES) return call.respondCode(HttpStatusCode.PayloadTooLarge, "TOO_LARGE")

        val channel = call.receiveChannel()
        val head = ByteArray(PngHeader.LENGTH)
        val headRead = withTimeoutOrNull(BODY_TIMEOUT_MILLIS) {
            try {
                channel.readFully(head, 0, head.size)
                true
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                false // the body ended before a header
            }
        } ?: return call.respondError(HttpStatusCode.RequestTimeout)
        val size = if (headRead) PngHeader.dimensions(head) else null
        if (size == null) return call.respondCode(HttpStatusCode.UnsupportedMediaType, "NOT_PNG")
        if (!size.withinLimits) return call.respondCode(HttpStatusCode.UnprocessableEntity, "BAD_DIMENSIONS")

        val restLimit = MAX_UPLOAD_BYTES - head.size
        val rest = withTimeoutOrNull(UPLOAD_TIMEOUT_MILLIS) { channel.readRemaining(restLimit + 1L) }
            ?: return call.respondError(HttpStatusCode.RequestTimeout)
        if (rest.remaining > restLimit) {
            rest.release()
            return call.respondCode(HttpStatusCode.PayloadTooLarge, "TOO_LARGE")
        }
        val upload = api.storeCustomAsset(id, head + rest.readBytes(), caller)
        call.respondText(upload.json, ContentType.Application.Json, HttpStatusCode.fromValue(upload.status))
    }

    private suspend fun ApplicationCall.respondCode(status: HttpStatusCode, code: String) {
        val error = JsonObject().apply {
            addProperty("success", false)
            addProperty("code", code)
        }
        respondText(error.toString(), ContentType.Application.Json, status)
    }

    private suspend fun serveStatic(call: ApplicationCall, front: Map<String, ByteArray>) {
        val path = call.request.path().removePrefix("/").ifEmpty { INDEX }
        val bytes = front[path]
        if (bytes == null) {
            if (path == INDEX) return call.respondText(FALLBACK_PAGE, ContentType.Text.Html)
            return call.respondError(HttpStatusCode.NotFound)
        }
        call.respondBytes(bytes, ContentType.defaultForFilePath(path))
    }

    private fun sessionCookie(value: String, maxAgeSeconds: Long): String = buildString {
        append("${settings.sessionCookieName}=$value; Path=/; Max-Age=$maxAgeSeconds; HttpOnly; SameSite=Strict")
        if (settings.secureCookie) append("; Secure")
    }

    private fun ApplicationCall.sessionId(): String? = request.cookies[settings.sessionCookieName]

    private suspend fun ApplicationCall.respondError(status: HttpStatusCode) {
        val error = JsonObject().apply { addProperty("error", status.value) }
        respondText(error.toString(), ContentType.Application.Json, status)
    }

    private sealed interface Body {
        data class Text(val value: String) : Body
        data object TooLarge : Body
    }

    private sealed interface Credentials {
        val value: String

        data class Code(override val value: String) : Credentials
        data class Token(override val value: String) : Credentials {
            override fun toString(): String = "Token(***)"
        }
    }

    companion object {
        const val HEALTH_PATH = "/api/health"
        const val SESSION_PATH = "/api/session"
        const val SOCKET_PATH = "/ws"
        const val TEXTURES_PATH = "/textures"
        const val CUSTOM_ASSETS_PATH = "/assets/custom"
        const val UPLOAD_PATH = "/api/assets/custom"
        const val MATERIALS_PATH = "/materials"
        const val ITEM_TEXTURES_PATH = "/item-textures"
        const val VANILLA_TEXTURES_PATH = "/vanilla-textures"
        const val REQUEST_HEADER_VALUE = "1"

        /** The code (HTTP body, socket close reason) of a request refused while the player of the session is offline. */
        const val OWNER_OFFLINE = "ownerOffline"
        const val API_VERSION = 1

        /** Exhaustive: what this host really serves. A capability absent from the list is off for the front (fail-closed). */
        val CAPABILITIES = listOf(
            EditorNames.CAPABILITY_AUTH_SESSION,
            EditorNames.CAPABILITY_ASSETS_UPLOAD,
            EditorNames.CAPABILITY_TEST_IN_GAME,
            EditorNames.CAPABILITY_STATES_THREE_VALUED,
        )

        const val MAX_SESSION_BODY_BYTES = 4 * 1024

        /**
         * A socket message, fragments added up (1009 beyond). Requests are small (a menu is patched, not resent); an image
         * goes through [UPLOAD_PATH]. Small on purpose: each open socket may hold a handful of queued messages in memory.
         */
        const val MAX_MESSAGE_BYTES = 1024 * 1024

        /** An uploaded image, in bytes (the same 5 MiB as [CustomAssetStore.MAX_ASSET_SIZE_BYTES]). */
        const val MAX_UPLOAD_BYTES = CustomAssetStore.MAX_ASSET_SIZE_BYTES
        const val MAX_SOCKETS = 8

        /** Well above [MAX_SOCKETS] (an open socket may hold its permit) and what one admin's browser ever needs. */
        const val MAX_IN_FLIGHT_REQUESTS = 64

        /** POST and DELETE at once from one address group (a client that never sends its body holds one for [BODY_TIMEOUT_MILLIS]). */
        const val MAX_IN_FLIGHT_PER_GROUP = 8

        /** A grid of custom items asks for a few icons at once; a flood of unknown ids must not queue on the global region. */
        const val MAX_ITEM_TEXTURES_PER_SESSION = 4
        const val STOP_TIMEOUT_MILLIS = 2_000L

        /** How long [close] waits for the reply of a released publish to be written; shorter than [STOP_TIMEOUT_MILLIS]. */
        const val REPLY_DELIVERY_TIMEOUT_MILLIS = 1_000L

        /** The rest of an image, once its header was accepted. */
        private const val UPLOAD_TIMEOUT_MILLIS = 15_000L
        private const val IDLE_TIMEOUT_SECONDS = 30
        private const val IMAGE_CACHE_CONTROL = "private, max-age=30"

        /** Vanilla icons only change with Typewriter's jar: a day in this browser, never in a shared cache. */
        private const val ICON_CACHE_CONTROL = "private, max-age=86400"
        private const val ICON_SUFFIX = ".png"

        /** An asset id as the packs write them (`default:gui/icons/wing`); lowercase, at most 64 characters, no `..` (checked apart). */
        private val TEXTURE_ID = Regex("[a-z0-9_.:/-]{1,64}")

        /** An upload id: stricter than a custom image name, which also allows `-`. */
        private val UPLOAD_ID = Regex("[a-z0-9_]{1,64}")

        /** A body is at most [MAX_SESSION_BODY_BYTES]: a slow client has no reason to take longer. */
        private const val BODY_TIMEOUT_MILLIS = 2_000L
        private const val PING_PERIOD_MILLIS = 15_000L
        private const val SOCKET_TIMEOUT_MILLIS = 30_000L
        private const val NO_STORE = "no-store"
        private const val WEBSOCKET = "websocket"

        /** Own prefix: the class loader is shared with the other extensions, whose resources must never be served. */
        const val FRONT_ROOT = "omnigui-editor"
        private const val INDEX = "index.html"
        private val STATIC_PATH = Regex("""^[A-Za-z0-9_-][A-Za-z0-9._-]*(/[A-Za-z0-9_-][A-Za-z0-9._-]*)*$""")
        private val MISDIRECTED_REQUEST = HttpStatusCode(421, "Misdirected Request")

        /**
         * Every file under [FRONT_ROOT] next to its `index.html` (in the jar, or in a directory for tests), read once, by
         * path relative to [FRONT_ROOT]. Empty when there is no `index.html`. Names with a segment starting with a dot
         * (hidden files) or outside [STATIC_PATH] are left out, so they can never be served.
         */
        internal fun loadFront(loader: ClassLoader): Map<String, ByteArray> {
            val index = loader.getResource("$FRONT_ROOT/$INDEX") ?: return emptyMap()
            val prefix = "$FRONT_ROOT/"
            // No URL cache: a reloaded extension jar must not be read through the previous one's cached handle.
            val files = when (val connection = index.openConnection().apply { useCaches = false }) {
                is JarURLConnection -> connection.jarFile.use { jar ->
                    jar.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(prefix) }
                        .associate { entry -> entry.name.removePrefix(prefix) to jar.getInputStream(entry).use { it.readBytes() } }
                }
                else -> {
                    check(index.protocol == "file") { "the editor front cannot be read from a ${index.protocol}: URL" }
                    val root = Path.of(index.toURI()).parent
                    Files.walk(root).use { paths ->
                        paths.filter(Files::isRegularFile).toList()
                            .associate { root.relativize(it).joinToString("/") to Files.readAllBytes(it) }
                    }
                }
            }
            return files.filterKeys(STATIC_PATH::matches)
        }

        // Operator-facing placeholder of a build without the front (T5 bundles it); no script, so the CSP holds.
        private const val FALLBACK_PAGE =
            "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>OmniGUI Editor</title></head>" +
                "<body><h1>OmniGUI Editor</h1><p>The web editor is not bundled in this build.</p></body></html>"

        /** `{"status":"ok","api":1,"authenticated":…,"capabilities":[…]}`: no port, no client count. */
        internal fun health(authenticated: Boolean, capabilities: List<String> = CAPABILITIES): JsonObject = JsonObject().apply {
            addProperty("status", "ok")
            addProperty("api", API_VERSION)
            addProperty("authenticated", authenticated)
            add("capabilities", JsonArray().apply { capabilities.forEach(::add) })
        }

        /** `{"code": "…"}` or `{"token": "…"}`, exactly one of them, as strings; null for anything else. */
        private fun credentials(body: String): Credentials? {
            val json = runCatching { JsonParser.parseString(body) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            if (json.size() != 1) return null
            val (key, value) = json.entrySet().first()
            val text = value.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: return null
            return when (key) {
                EditorNames.LINK_CODE_KEY -> Credentials.Code(text)
                TOKEN_KEY -> Credentials.Token(text)
                else -> null
            }
        }

        private const val TOKEN_KEY = "token"
    }
}
