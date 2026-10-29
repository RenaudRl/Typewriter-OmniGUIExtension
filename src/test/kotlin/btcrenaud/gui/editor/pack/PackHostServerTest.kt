package btcrenaud.gui.editor.pack

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PackHostServerTest {

    private val server = PackHostServer.start("127.0.0.1", 0)
    private val client = HttpClient.newHttpClient()
    private val zip = byteArrayOf(0x50, 0x4B, 3, 4, 9, 9, 9)

    @AfterTest
    fun stop() = server.close()

    private fun send(method: String, path: String): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port}$path"))
            .method(method, HttpRequest.BodyPublishers.noBody()).build()
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray())
    }

    @Test
    fun `nothing is served before a pack is published`() {
        assertEquals(503, send("GET", "/pack.zip").statusCode())
        assertEquals(503, send("GET", "/pack.sha1").statusCode())
    }

    @Test
    fun `serves the published pack and its sha1`() {
        server.publish(zip)

        val response = send("GET", "/pack.zip")
        assertEquals(200, response.statusCode())
        assertContentEquals(zip, response.body())
        assertEquals("application/zip", response.headers().firstValue("Content-Type").get())
        assertEquals(PackHostServer.sha1Hex(zip), String(send("GET", "/pack.sha1").body(), Charsets.US_ASCII))
        assertEquals(PackHostServer.sha1Hex(zip), server.sha1())
    }

    @Test
    fun `a new publication replaces the pack served`() {
        server.publish(zip)
        val next = byteArrayOf(1, 2, 3)

        server.publish(next)

        assertContentEquals(next, send("GET", "/pack.zip").body())
    }

    @Test
    fun `HEAD answers with the length and no body`() {
        server.publish(zip)

        val response = send("HEAD", "/pack.zip")

        assertEquals(200, response.statusCode())
        assertEquals(0, response.body().size)
    }

    @Test
    fun `no other path is served, whatever the form of the request`() {
        server.publish(zip)
        val paths = listOf(
            "/", "/pack", "/pack.zip/", "/pack.zip/x", "/PACK.ZIP", "/%70ack.zip", "/pack.zip%00", "/..%2fpack.zip",
            "/%2e%2e/pack.zip", "/../pack.zip", "/pack.zip/..", "/etc/passwd", "/pack.sha1/extra",
        )
        for (path in paths) {
            // HttpClient normalizes some of these, so the raw socket below sends the ones it would clean.
            assertEquals(404, send("GET", path).statusCode(), path)
        }
    }

    @Test
    fun `a raw dotted path is refused as well`() {
        server.publish(zip)
        for (path in listOf("/../pack.zip", "/./pack.zip", "/pack.zip/../../secret", "//pack.zip")) {
            Socket("127.0.0.1", server.port).use { socket ->
                socket.getOutputStream().write("GET $path HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".toByteArray())
                val status = socket.getInputStream().bufferedReader().readLine()
                // 404, or 400 where the JDK refuses the request line itself ("//pack.zip"): never the pack.
                assertTrue(status.startsWith("HTTP/1.1 404") || status.startsWith("HTTP/1.1 400"), "$path -> $status")
            }
        }
    }

    @Test
    fun `only GET and HEAD are accepted`() {
        server.publish(zip)

        for (method in listOf("POST", "PUT", "DELETE", "PATCH")) {
            val response = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port}/pack.zip"))
                .method(method, HttpRequest.BodyPublishers.ofByteArray(byteArrayOf(1))).build()
                .let { client.send(it, HttpResponse.BodyHandlers.ofByteArray()) }
            assertEquals(405, response.statusCode(), method)
            assertEquals("GET, HEAD", response.headers().firstValue("Allow").get())
        }
    }

    @Test
    fun `an address that cannot be bound is an IOException for the caller to report`() {
        assertFailsWith<java.io.IOException> { PackHostServer.start("127.0.0.1", server.port) }
        assertFailsWith<java.io.IOException> { PackHostServer.start("no.such.host.invalid", 0) }
    }
}
