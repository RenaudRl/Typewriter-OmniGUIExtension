package btcrenaud.gui.editor.pack

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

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

    /** Waits, bounded, for something that happens on the server's own threads. */
    private fun awaitTrue(what: String, timeoutMillis: Long = 8_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("still not true after $timeoutMillis ms: $what")
            Thread.sleep(10)
        }
    }

    private fun connect(host: PackHostServer): Socket = Socket("127.0.0.1", host.port).apply { soTimeout = 5_000 }

    private fun Socket.statusLine(): String? = getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine()

    private fun Socket.sendGet(path: String) =
        getOutputStream().write("GET $path HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".toByteArray()).also { getOutputStream().flush() }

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
        assertEquals("close", response.headers().firstValue("Connection").get(), "one request per connection")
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
        assertEquals(zip.size.toString(), response.headers().firstValue("Content-Length").get())
    }

    @Test
    fun `no other path is served, whatever the form of the request`() {
        server.publish(zip)
        val paths = listOf(
            "/", "/pack", "/pack.zip/", "/pack.zip/x", "/PACK.ZIP", "/%70ack.zip", "/pack.zip%00", "/..%2fpack.zip",
            "/%2e%2e/pack.zip", "/../pack.zip", "/pack.zip/..", "/etc/passwd", "/pack.sha1/extra", "/pack.zip?x=1",
        )
        for (path in paths) {
            // HttpClient normalizes some of these, so the raw socket below sends the ones it would clean.
            assertEquals(404, send("GET", path).statusCode(), path)
        }
    }

    @Test
    fun `a raw dotted path is refused as well`() {
        server.publish(zip)
        for (path in listOf("/../pack.zip", "/./pack.zip", "/pack.zip/../../secret", "//pack.zip", "http://127.0.0.1/pack.zip", "*", "/pack.sha1?", "/pack.zip#x")) {
            connect(server).use { socket ->
                socket.sendGet(path)
                val status = socket.statusLine()
                assertTrue(status != null && status.startsWith("HTTP/1.1 404"), "$path -> $status")
            }
        }
    }

    @Test
    fun `404, 405 and 503 carry no body`() {
        for ((request, status) in listOf(
            "GET /nope HTTP/1.1" to "404",
            "DELETE /pack.zip HTTP/1.1" to "405",
            "GET /pack.zip HTTP/1.1" to "503",
        )) {
            connect(server).use { socket ->
                socket.getOutputStream().write("$request\r\nHost: x\r\n\r\n".toByteArray())
                val raw = String(socket.getInputStream().readAllBytes(), Charsets.ISO_8859_1)
                assertTrue(raw.startsWith("HTTP/1.1 $status "), raw)
                assertTrue(raw.endsWith("\r\n\r\n"), "nothing after the headers: $raw")
                assertTrue("Content-Length: 0\r\n" in raw, raw)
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
    fun `a malformed request line is a 400 and a request over the header limit a 431`() {
        for (garbage in listOf("BLAH\r\n\r\n", "GET /pack.zip\r\n\r\n", "GET  /pack.zip HTTP/1.1\r\n\r\n", "GET /pack.zip SPDY/3\r\n\r\n")) {
            connect(server).use { socket ->
                socket.getOutputStream().write(garbage.toByteArray())
                assertEquals("HTTP/1.1 400 Bad Request", socket.statusLine(), garbage)
            }
        }
        connect(server).use { socket ->
            val padding = "a".repeat(PackHostServer.MAX_REQUEST_BYTES + 100)
            socket.getOutputStream().write("GET /pack.zip HTTP/1.1\r\nX-Padding: $padding\r\n\r\n".toByteArray())
            assertEquals("HTTP/1.1 431 Request Header Fields Too Large", socket.statusLine())
        }
    }

    @Test
    fun `a request that fits the header limit is served, even when sent in pieces`() {
        server.publish(zip)
        connect(server).use { socket ->
            val request = "GET /pack.sha1 HTTP/1.1\r\nHost: x\r\nX-Padding: ${"a".repeat(PackHostServer.MAX_REQUEST_BYTES - 100)}\r\n\r\n".toByteArray()
            assertTrue(request.size <= PackHostServer.MAX_REQUEST_BYTES)
            request.asList().chunked(1000).forEach { socket.getOutputStream().write(it.toByteArray()); socket.getOutputStream().flush() }
            assertEquals("HTTP/1.1 200 OK", socket.statusLine())
        }
    }

    @Test
    fun `a bind address must be an IP address, never looked up`() {
        for (name in listOf("localhost", "no.such.host.invalid", "999.1.1.1", "1.2.3", "", "0x7f.0.0.1", "example.com:80")) {
            assertFailsWith<IllegalArgumentException>(name) { PackHostServer.start(name, 0) }
        }
        PackHostServer.start("  127.0.0.1 ", 0).close()
    }

    @Test
    fun `an address that cannot be bound is an IOException for the caller to report`() {
        assertFailsWith<IOException> { PackHostServer.start("127.0.0.1", server.port) }
    }

    @Test
    fun `a client that sends its request a byte at a time is cut off within the header deadline`() {
        val limits = PackHostServer.Limits(headerTimeoutMillis = 600, exchangeTimeoutMillis = 30_000, readTimeoutMillis = 10_000)
        PackHostServer.start("127.0.0.1", 0, limits).use { host ->
            connect(host).use { socket ->
                val started = System.nanoTime()
                // A byte every 100 ms would take 10 s to finish the headers, and never trips the 10 s read timeout.
                val dripper = thread(isDaemon = true) {
                    try {
                        val out = socket.getOutputStream()
                        "GET /pack.zip HTTP/1.1\r\nHost: x\r\nX-Slow: ${"a".repeat(200)}".forEach { out.write(it.code); out.flush(); Thread.sleep(100) }
                    } catch (_: IOException) {
                    }
                }
                val closed = try {
                    socket.getInputStream().read() == -1
                } catch (_: java.net.SocketTimeoutException) {
                    false
                } catch (_: IOException) {
                    true // reset: the server closed with bytes still unread
                }
                dripper.join()
                assertTrue(closed, "the server must close the connection by itself")
                val elapsedMillis = (System.nanoTime() - started) / 1_000_000
                assertTrue(elapsedMillis < 4_000, "closed after $elapsedMillis ms, long after the 600 ms header deadline")
            }
            awaitTrue("the slot of the slow client is free") { host.activeConnections == 0 }
        }
    }

    @Test
    fun `no more connections than the limit are served, the next gets a 503, and a freed slot is reusable`() {
        PackHostServer.start("127.0.0.1", 0, PackHostServer.Limits(maxConnections = 3, maxConnectionsPerIp = 10)).use { host ->
            host.publish(zip)
            val idle = List(3) { connect(host) }
            try {
                awaitTrue("three connections accepted") { host.activeConnections == 3 }

                connect(host).use { extra -> assertEquals("HTTP/1.1 503 Service Unavailable", extra.statusLine()) }
                assertEquals(3, host.activeConnections, "a refused connection holds nothing")

                idle.first().close()
                awaitTrue("one slot freed") { host.activeConnections == 2 }
                connect(host).use { again ->
                    again.sendGet("/pack.sha1")
                    assertEquals("HTTP/1.1 200 OK", again.statusLine())
                }
            } finally {
                idle.forEach { it.close() }
            }
        }
    }

    @Test
    fun `one address cannot take more connections than its limit`() {
        PackHostServer.start("127.0.0.1", 0, PackHostServer.Limits(maxConnections = 10, maxConnectionsPerIp = 2)).use { host ->
            val idle = List(2) { connect(host) }
            try {
                awaitTrue("two connections accepted") { host.activeConnections == 2 }

                connect(host).use { extra -> assertEquals("HTTP/1.1 503 Service Unavailable", extra.statusLine()) }

                idle.first().close()
                awaitTrue("the address is back under its limit") { host.activeConnections == 1 }
                connect(host).use { again ->
                    again.sendGet("/nope")
                    assertEquals("HTTP/1.1 404 Not Found", again.statusLine())
                }
            } finally {
                idle.forEach { it.close() }
            }
        }
    }

    @Test
    fun `a client that never reads its response does not hold up another client, and loses its slot at the deadline`() {
        val limits = PackHostServer.Limits(maxConnections = 4, exchangeTimeoutMillis = 1_500, headerTimeoutMillis = 1_500)
        PackHostServer.start("127.0.0.1", 0, limits).use { host ->
            val big = ByteArray(16 * 1024 * 1024) { it.toByte() }
            host.publish(big)
            connect(host).use { stuck ->
                stuck.sendGet("/pack.zip")
                // The first client asked and reads nothing: its worker is blocked writing, or has finished into the buffers.

                val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${host.port}/pack.zip")).build()
                val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
                assertEquals(200, response.statusCode())
                assertContentEquals(big, response.body(), "the second client got the whole pack")

                awaitTrue("the slot of the client that does not read is freed", timeoutMillis = 10_000) { host.activeConnections == 0 }
            }
        }
    }

    @Test
    fun `an IPv4 address is counted by itself, an IPv6 address by its 64 bit prefix`() {
        fun group(text: String) = PackHostServer.addressGroup(java.net.InetAddress.getByName(text))

        assertEquals(group("2001:db8:1:2::1"), group("2001:db8:1:2:ffff:eeee:dddd:cccc"), "one subscriber, many addresses")
        assertTrue(group("2001:db8:1:2::1") != group("2001:db8:1:3::1"), "another /64 is another client")
        assertTrue(group("192.0.2.1") != group("192.0.2.2"), "IPv4 addresses stay apart")
        assertTrue(group("192.0.2.1") != group("2001:db8:1:2::1"))
        assertEquals(group("192.0.2.1"), group("::ffff:192.0.2.1"), "an IPv4-mapped address is the IPv4 address")
    }

    @Test
    fun `a client that keeps sending after its answer is let go within the linger budget, not at the exchange deadline`() {
        val limits = PackHostServer.Limits(exchangeTimeoutMillis = 30_000, headerTimeoutMillis = 30_000, readTimeoutMillis = 10_000)
        PackHostServer.start("127.0.0.1", 0, limits).use { host ->
            connect(host).use { socket ->
                val started = System.nanoTime()
                socket.getOutputStream().write("POST /pack.zip HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
                // A byte every 40 ms: each read would succeed, so a timeout per read never fires.
                val dripper = thread(isDaemon = true) {
                    try {
                        repeat(300) { socket.getOutputStream().write(1); socket.getOutputStream().flush(); Thread.sleep(40) }
                    } catch (_: IOException) {
                    }
                }

                awaitTrue("the connection is let go", timeoutMillis = 10_000) { host.activeConnections == 0 }
                val elapsedMillis = (System.nanoTime() - started) / 1_000_000
                assertTrue(elapsedMillis < PackHostServer.LINGER_BUDGET_MILLIS + 2_500, "held for $elapsedMillis ms")
                dripper.join(15_000)
            }
        }
    }

    private fun threads(failWith: () -> Throwable?): java.util.concurrent.ThreadFactory = java.util.concurrent.ThreadFactory { task ->
        failWith()?.let { throw it }
        Thread(task).apply { isDaemon = true }
    }

    @Test
    fun `an error while taking a connection frees what it held, is logged without the address, and the server goes on`() {
        val logged = java.util.concurrent.CopyOnWriteArrayList<String>()
        var failures = 1
        val factory = threads { if (failures-- > 0) InternalError("no thread today") else null }
        PackHostServer.start("127.0.0.1", 0, PackHostServer.Limits(maxConnections = 2, maxConnectionsPerIp = 2), logged::add, factory).use { host ->
            host.publish(zip)

            connect(host).use { first ->
                val dropped = try {
                    first.getInputStream().read() == -1
                } catch (_: IOException) {
                    true
                }
                assertTrue(dropped, "the connection that could not be served is closed")
            }
            awaitTrue("the permit came back") { host.activeConnections == 0 }
            assertEquals(1, logged.size, logged.toString())
            assertTrue("127.0.0.1" !in logged.single(), logged.single())

            connect(host).use { second ->
                second.sendGet("/pack.sha1")
                assertEquals("HTTP/1.1 200 OK", second.statusLine(), "the next connection is served")
            }
        }
    }

    @Test
    fun `an out of memory while taking a connection frees what it held before it goes on`() {
        PackHostServer.start(
            "127.0.0.1", 0, PackHostServer.Limits(maxConnections = 2), {}, threads { OutOfMemoryError("test") },
        ).use { host ->
            connect(host).use { socket ->
                val dropped = try {
                    socket.getInputStream().read() == -1
                } catch (_: IOException) {
                    true
                }
                assertTrue(dropped)
            }
            awaitTrue("the permit came back") { host.activeConnections == 0 }
        }
    }

    @Test
    fun `closing the server frees its port and cuts the connections it holds`() {
        val host = PackHostServer.start("127.0.0.1", 0, PackHostServer.Limits(maxConnections = 2))
        val port = host.port
        val idle = connect(host)
        awaitTrue("connection accepted") { host.activeConnections == 1 }

        host.close()

        val cut = try {
            idle.getInputStream().read() == -1
        } catch (_: IOException) {
            true
        }
        assertTrue(cut, "the idle connection is closed with the server")
        ServerSocket().use { again -> again.bind(InetSocketAddress("127.0.0.1", port)) }
        awaitTrue("the workers of the cut connections gave their slots back") { host.activeConnections == 0 }
        idle.close()
    }
}
