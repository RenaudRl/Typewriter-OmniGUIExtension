package btcrenaud.gui.editor.web

import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.launch
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The open editor sockets, for the events the server pushes to every client as `{"event":"...","data":...}` frames
 * (`guiAssetsUpdate`: an image was added or deleted, every open editor reloads its list).
 *
 * A push never waits for a client: a socket whose outgoing queue is full or closed is dropped from the hub (its own
 * ping timeout then ends it), so one stalled browser cannot hold the others back.
 *
 * Each socket is filed under the digest of its session id (never the id itself, as in [EditorSessions]), so a session
 * that ends cuts its sockets at once instead of leaving a page that says "Connected" until its next request.
 */
internal class EditorSessionHub {

    private class Socket(val session: WebSocketSession, val sessionKey: String?)

    private val sockets = ConcurrentHashMap<String, Socket>()

    val connectedCount: Int get() = sockets.size

    fun register(session: WebSocketSession, sessionId: String? = null): String =
        UUID.randomUUID().toString().also { sockets[it] = Socket(session, sessionId?.let(::keyOf)) }

    fun unregister(id: String) {
        sockets.remove(id)
    }

    /** Pushes [event] to every connected client. [data] must be a valid JSON document (object, array or primitive). */
    fun broadcast(event: String, data: String) {
        if (sockets.isEmpty()) return
        val frame = """{"event":"${event.escapeJson()}","data":$data}"""
        for ((id, socket) in sockets) {
            if (!socket.session.outgoing.trySend(Frame.Text(frame)).isSuccess) sockets.remove(id)
        }
    }

    /**
     * Closes, with 1008 `session closed`, every socket opened with [sessionId]: the session was closed (signed out,
     * here or in another tab). Never waits for a client, like [broadcast]: each close runs in the socket's own scope,
     * which flushes it and dies with the socket. Returns how many sockets were told.
     */
    fun closeSession(sessionId: String?): Int {
        val key = sessionId?.let(::keyOf) ?: return 0
        var told = 0
        for ((id, socket) in sockets) {
            if (socket.sessionKey != key) continue
            sockets.remove(id)
            // The client answers the close frame, which ends the handler's `incoming` loop; a silent one hits the ping timeout.
            socket.session.launch { socket.session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, SESSION_CLOSED)) }
            told++
        }
        return told
    }

    fun shutdown() = sockets.clear()

    private fun keyOf(sessionId: String): String = HexFormat.of().formatHex(sha256(sessionId))

    companion object {
        /** Close reason of a socket whose session is gone; the front reads 1008 alone. */
        const val SESSION_CLOSED = "session closed"
    }
}
