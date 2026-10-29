package btcrenaud.gui.editor.server

import io.ktor.http.ContentType
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText

/**
 * Feasibility probe for the editor host (L5, T2): a Ktor CIO server answering `GET /api/health` and echoing
 * text frames on `/ws`. It proves that the relocated Ktor starts, binds, stops and rebinds the same port next
 * to the engine's own Ktor/Netty panel. Wired to no public entry: only tests (and a throwaway bench build)
 * start it. Loopback by default; no Bukkit call anywhere, so it is safe on any thread.
 */
internal class EditorServerSpike(private val port: Int, private val host: String = "127.0.0.1") : AutoCloseable {

    private var server: AutoCloseable? = null

    @Synchronized
    fun start() {
        check(server == null) { "already started" }
        val running = embeddedServer(CIO, port = port, host = host) {
            install(WebSockets)
            routing {
                get("/api/health") { call.respondText("""{"status":"ok"}""", ContentType.Application.Json) }
                webSocket("/ws") {
                    for (frame in incoming) {
                        if (frame is Frame.Text) send(Frame.Text(frame.readText()))
                    }
                }
            }
        }.start(wait = false)
        server = AutoCloseable { running.stop(gracePeriodMillis = 0, timeoutMillis = STOP_TIMEOUT_MILLIS) }
    }

    @Synchronized
    override fun close() {
        server?.close()
        server = null
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 2_000L
    }
}
