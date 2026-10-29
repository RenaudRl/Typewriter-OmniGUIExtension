package btcrenaud.gui.editor.web

import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The open editor sockets, for the events the server pushes to every client as `{"event":"...","data":...}` frames
 * (`guiAssetsUpdate`: an image was added or deleted, every open editor reloads its list).
 *
 * A push never waits for a client: a socket whose outgoing queue is full or closed is dropped from the hub (its own
 * ping timeout then ends it), so one stalled browser cannot hold the others back.
 */
internal class EditorSessionHub {

    private val sockets = ConcurrentHashMap<String, WebSocketSession>()

    val connectedCount: Int get() = sockets.size

    fun register(session: WebSocketSession): String = UUID.randomUUID().toString().also { sockets[it] = session }

    fun unregister(id: String) {
        sockets.remove(id)
    }

    /** Pushes [event] to every connected client. [data] must be a valid JSON document (object, array or primitive). */
    fun broadcast(event: String, data: String) {
        if (sockets.isEmpty()) return
        val frame = """{"event":"${event.escapeJson()}","data":$data}"""
        for ((id, session) in sockets) {
            if (!session.outgoing.trySend(Frame.Text(frame)).isSuccess) sockets.remove(id)
        }
    }

    fun shutdown() = sockets.clear()
}
