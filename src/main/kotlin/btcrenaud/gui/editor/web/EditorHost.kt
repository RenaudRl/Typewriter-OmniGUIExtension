package btcrenaud.gui.editor.web

import btcrenaud.gui.GuiConstants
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
import io.ktor.utils.io.core.readText
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeoutOrNull
import java.net.JarURLConnection
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * The web editor host (L5 T6): Ktor CIO, relocated in the jar, bound to [EditorSettings.bind]. It serves the editor
 * front, opens sessions from a one-time link code or the long token, and carries the editor WebSocket. Routes:
 * `GET /api/health`, `POST|DELETE /api/session`, `GET /ws`, and the static files of `omnigui-editor/` in the jar (a
 * minimal page when the front is not bundled). Nothing else: no debug route, no pack, no `/gui-config.js`.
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
) : AutoCloseable {

    private val guards = RequestGuards(settings.allowedHostNames, settings.publicBase)
    private val openSockets = AtomicInteger()
    private val inFlight = Semaphore(maxInFlight)
    private val inFlightByGroup = ConcurrentHashMap<String, Int>()
    private var server: ApplicationEngine? = null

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
        server?.stop(gracePeriodMillis = 0, timeoutMillis = STOP_TIMEOUT_MILLIS)
        server = null
    }

    /**
     * The one-time link `<public-url>/#code=<code>`. The code travels in the fragment, which a browser never sends:
     * it reaches no proxy log and no Referer, and a link-preview robot that GETs the URL cannot consume it.
     */
    fun issueLink(): String = "${settings.publicBase}/#${EditorNames.LINK_CODE_KEY}=${sessions.issueCode()}"

    private fun Application.module(front: Map<String, ByteArray>) {
        install(WebSockets) {
            maxFrameSize = GuiConstants.MAX_FRAME_PAYLOAD.toLong()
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
                call.respondText(health(sessions.isValid(call.sessionId())).toString(), ContentType.Application.Json)
            }
            post(SESSION_PATH) { openSession(call) }
            delete(SESSION_PATH) {
                sessions.close(call.sessionId())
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
                try {
                    for (frame in incoming) {
                        // A session closed (DELETE) or expired while the socket is open ends the socket at its next frame.
                        if (!sessions.isValid(sessionId)) {
                            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "session closed"))
                            break
                        }
                        // Echo until the dispatcher (T7) takes over.
                        if (frame is Frame.Text) send(Frame.Text(frame.readText()))
                    }
                } finally {
                    openSockets.decrementAndGet()
                }
            }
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
        call.respondText(health(authenticated = true).toString(), ContentType.Application.Json)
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
        const val REQUEST_HEADER_VALUE = "1"
        const val API_VERSION = 1

        /** Exhaustive: what this host really serves. A capability absent from the list is off for the front (fail-closed). */
        val CAPABILITIES = listOf(EditorNames.CAPABILITY_AUTH_SESSION)

        const val MAX_SESSION_BODY_BYTES = 4 * 1024
        const val MAX_SOCKETS = 8

        /** Well above [MAX_SOCKETS] (an open socket may hold its permit) and what one admin's browser ever needs. */
        const val MAX_IN_FLIGHT_REQUESTS = 64

        /** POST and DELETE at once from one address group (a client that never sends its body holds one for [BODY_TIMEOUT_MILLIS]). */
        const val MAX_IN_FLIGHT_PER_GROUP = 8
        const val STOP_TIMEOUT_MILLIS = 2_000L
        private const val IDLE_TIMEOUT_SECONDS = 30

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
        internal fun health(authenticated: Boolean): JsonObject = JsonObject().apply {
            addProperty("status", "ok")
            addProperty("api", API_VERSION)
            addProperty("authenticated", authenticated)
            add("capabilities", JsonArray().apply { CAPABILITIES.forEach(::add) })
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
