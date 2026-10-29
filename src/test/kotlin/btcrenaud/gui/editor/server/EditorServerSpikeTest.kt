package btcrenaud.gui.editor.server

import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class EditorServerSpikeTest {

    private val client = HttpClient.newHttpClient()

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun health(port: Int): HttpResponse<String> =
        client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/health")).build(), HttpResponse.BodyHandlers.ofString())

    /** Sends one text frame and returns the frame echoed back. */
    private fun echo(port: Int, text: String): String {
        val answer = CompletableFuture<String>()
        val listener = object : WebSocket.Listener {
            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                answer.complete(data.toString())
                return null
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                answer.completeExceptionally(error)
            }
        }
        val socket = client.newWebSocketBuilder().buildAsync(URI("ws://127.0.0.1:$port/ws"), listener).get(5, TimeUnit.SECONDS)
        try {
            socket.sendText(text, true).get(5, TimeUnit.SECONDS)
            return answer.get(5, TimeUnit.SECONDS)
        } finally {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `health answers 200 with the status`() {
        val port = freePort()
        EditorServerSpike(port).use { server ->
            server.start()
            val response = health(port)
            assertEquals(200, response.statusCode())
            assertEquals("""{"status":"ok"}""", response.body())
        }
    }

    @Test
    fun `websocket echoes a text frame`() {
        val port = freePort()
        EditorServerSpike(port).use { server ->
            server.start()
            assertEquals("hello editor", echo(port, "hello editor"))
        }
    }

    @Test
    fun `stops and restarts three times on the same port without a bind error`() {
        val port = freePort()
        repeat(3) { round ->
            EditorServerSpike(port).use { server ->
                server.start()
                assertEquals(200, health(port).statusCode(), "round $round")
                assertEquals("round $round", echo(port, "round $round"))
            }
        }
    }

    @Test
    fun `a stopped server no longer listens`() {
        val port = freePort()
        EditorServerSpike(port).use { it.start() }
        // The listener is closed on return: the port can be taken by anything else right away.
        ServerSocket(port).close()
    }
}
