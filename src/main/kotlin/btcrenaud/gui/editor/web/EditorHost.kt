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
import java.util.concurrent.atomic.AtomicInteger

/**
 * The web editor host (L5 T6): Ktor CIO, relocated in the jar, bound to [EditorSettings.bind]. It serves the editor
 * front, opens sessions from a one-time link code or the long token, and carries the editor WebSocket. Routes:
 * `GET /api/health`, `POST|DELETE /api/session`, `GET /ws`, and the static files of `web/` in the jar (a minimal page
 * when the front is not bundled). Nothing else: no debug route, no pack, no `/gui-config.js`.
 *
 * Every request first passes the guards (see [RequestGuards]): `Host` allowlist (421), `Origin` on POST, DELETE and
 * the WebSocket opening (403), [EditorNames.REQUEST_HEADER] on POST and DELETE (403), the session cookie on the
 * WebSocket opening (403, before the upgrade). Every answer carries the CSP and `nosniff`.
 *
 * No Bukkit API is called here: Ktor threads never touch the server. [close] releases the port within
 * [STOP_TIMEOUT_MILLIS]; sessions die with the instance.
 */
internal class EditorHost(
    private val settings: EditorSettings,
    private val sessions: EditorSessions = EditorSessions(),
    private val limiter: SessionRateLimiter = SessionRateLimiter(),
    /** Where the static front is looked up (`web/…`); the extension's own class loader in production. */
    private val webRoot: ClassLoader = EditorHost::class.java.classLoader,
) : AutoCloseable {

    private val guards = RequestGuards(settings.allowedHostNames, settings.publicBase)
    private val openSockets = AtomicInteger()
    private var server: ApplicationEngine? = null

    /** Binds and starts serving; throws when the address cannot be bound (the caller reports it). */
    @Synchronized
    fun start() {
        check(server == null) { "already started" }
        server = embeddedServer(
            CIO,
            port = settings.port,
            host = settings.bind,
            configure = { connectionIdleTimeoutSeconds = IDLE_TIMEOUT_SECONDS },
        ) { module() }.start(wait = false)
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

    private fun Application.module() {
        install(WebSockets) {
            maxFrameSize = GuiConstants.MAX_FRAME_PAYLOAD.toLong()
            pingPeriodMillis = PING_PERIOD_MILLIS
            timeoutMillis = SOCKET_TIMEOUT_MILLIS
        }
        intercept(ApplicationCallPipeline.Plugins) {
            RequestGuards.SECURITY_HEADERS.forEach { (name, value) -> call.response.header(name, value) }
            val refused = rejection(call) ?: return@intercept
            call.respondError(refused)
            finish()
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
            get("{path...}") { serveStatic(call) }
        }
    }

    /** The status that refuses [call] before any route, or null when it may go on. */
    private fun rejection(call: ApplicationCall): HttpStatusCode? {
        val request = call.request
        val host = request.headers[HttpHeaders.Host]
        if (!guards.isHostAllowed(host)) return MISDIRECTED_REQUEST
        val method = request.httpMethod
        val changesState = method == HttpMethod.Post || method == HttpMethod.Delete
        val opensSocket = request.path() == SOCKET_PATH
        if ((changesState || opensSocket) && !guards.isOriginAllowed(request.headers[HttpHeaders.Origin], host)) return HttpStatusCode.Forbidden
        if (changesState && request.headers[EditorNames.REQUEST_HEADER] != REQUEST_HEADER_VALUE) return HttpStatusCode.Forbidden
        if (opensSocket && !sessions.isValid(call.sessionId())) return HttpStatusCode.Forbidden
        return null
    }

    private suspend fun openSession(call: ApplicationCall) {
        call.response.header(HttpHeaders.CacheControl, NO_STORE)
        if (!limiter.tryAcquire(SessionRateLimiter.groupOf(call.request.local.remoteAddress))) {
            return call.respondError(HttpStatusCode.TooManyRequests)
        }
        val body = when (val read = withTimeoutOrNull(BODY_TIMEOUT_MILLIS) { readBounded(call) }) {
            null -> return call.respondError(HttpStatusCode.RequestTimeout)
            Body.TooLarge -> return call.respondError(HttpStatusCode.PayloadTooLarge)
            is Body.Text -> read.value
        }
        val credentials = credentials(body) ?: return call.respondError(HttpStatusCode.BadRequest)
        val sessionId = when (credentials) {
            is Credentials.Code -> sessions.redeemCode(credentials.value)
            is Credentials.Token -> if (settings.token.matches(credentials.value)) sessions.open() else null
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

    private suspend fun serveStatic(call: ApplicationCall) {
        val path = call.request.path().removePrefix("/").ifEmpty { INDEX }
        // No segment may start with a dot, so `.`, `..` and hidden files are out; `%` is out, so no encoded traversal.
        if (!STATIC_PATH.matches(path)) {
            return call.respondError(HttpStatusCode.NotFound)
        }
        val resource = webRoot.getResource("$WEB_ROOT/$path")
        if (resource == null) {
            if (path == INDEX) return call.respondText(FALLBACK_PAGE, ContentType.Text.Html)
            return call.respondError(HttpStatusCode.NotFound)
        }
        // No URL cache: a reloaded extension jar must not be read through the previous one's cached handle.
        val bytes = resource.openConnection().apply { useCaches = false }.getInputStream().use { it.readBytes() }
        call.respondBytes(bytes, ContentType.defaultForFilePath(path))
    }

    private fun sessionCookie(value: String, maxAgeSeconds: Long): String = buildString {
        append("${EditorNames.SESSION_COOKIE}=$value; Path=/; Max-Age=$maxAgeSeconds; HttpOnly; SameSite=Strict")
        if (settings.secureCookie) append("; Secure")
    }

    private fun ApplicationCall.sessionId(): String? = request.cookies[EditorNames.SESSION_COOKIE]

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
        const val STOP_TIMEOUT_MILLIS = 2_000L
        private const val IDLE_TIMEOUT_SECONDS = 30
        private const val BODY_TIMEOUT_MILLIS = 10_000L
        private const val PING_PERIOD_MILLIS = 15_000L
        private const val SOCKET_TIMEOUT_MILLIS = 30_000L
        private const val NO_STORE = "no-store"
        private const val WEB_ROOT = "web"
        private const val INDEX = "index.html"
        private val STATIC_PATH = Regex("""^[A-Za-z0-9_-][A-Za-z0-9._-]*(/[A-Za-z0-9_-][A-Za-z0-9._-]*)*$""")
        private val MISDIRECTED_REQUEST = HttpStatusCode(421, "Misdirected Request")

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
