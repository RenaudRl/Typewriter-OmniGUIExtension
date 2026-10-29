package btcrenaud.gui.editor.pack

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Serves the generated resource pack, and nothing else, over HTTP: `GET`/`HEAD` of `/pack.zip` and
 * `/pack.sha1`. Players download the pack from it; it carries no secret and no editor API (the editor
 * has its own server and its own port).
 *
 * The files served are two in-memory values set by [publish]; no part of the request is ever turned
 * into a path, so there is nothing to traverse. Every other path is a 404, every other method a 405.
 * Requests are not logged.
 *
 * Built on the JDK's `com.sun.net.httpserver`, so the Standalone pack needs no web framework. It does
 * not limit the number of connections: put a reverse proxy in front of an exposed server.
 */
class PackHostServer private constructor(
    private val server: HttpServer,
    private val executor: ExecutorService,
) : AutoCloseable {

    private class Hosted(val zip: ByteArray, val sha1: String)

    @Volatile
    private var hosted: Hosted? = null

    /** The port the server really listens on (the one asked for, unless that was 0). */
    val port: Int get() = server.address.port

    /** Serves [zip] from now on; the previous pack is served until this call returns. */
    fun publish(zip: ByteArray) {
        hosted = Hosted(zip, sha1Hex(zip))
    }

    /** SHA-1 (hex) of the pack being served, or null before the first [publish]. */
    fun sha1(): String? = hosted?.sha1

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        exchange.use {
            val head = exchange.requestMethod == "HEAD"
            if (!head && exchange.requestMethod != "GET") {
                exchange.responseHeaders.add("Allow", "GET, HEAD")
                exchange.sendResponseHeaders(405, -1)
                return
            }
            // rawPath: a percent-encoded or dotted path matches nothing and falls to the 404.
            val route = when (exchange.requestURI.rawPath) {
                PackSettings.PACK_PATH -> "application/zip"
                SHA1_PATH -> "text/plain; charset=utf-8"
                else -> {
                    exchange.sendResponseHeaders(404, -1)
                    return
                }
            }
            val current = hosted
            if (current == null) {
                exchange.sendResponseHeaders(503, -1)
                return
            }
            val body = if (route == "application/zip") current.zip else current.sha1.toByteArray(Charsets.US_ASCII)
            exchange.responseHeaders.add("Content-Type", route)
            exchange.responseHeaders.add("Cache-Control", "no-cache")
            if (head) {
                exchange.responseHeaders.add("Content-Length", body.size.toString())
                exchange.sendResponseHeaders(200, -1)
                return
            }
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.write(body)
        }
    }

    companion object {
        const val SHA1_PATH = "/pack.sha1"

        /**
         * Starts a server on [bindAddress]:[port] (0 picks a free port).
         * Throws [IOException] when the address cannot be bound; the caller reports it and goes on without hosting.
         */
        fun start(bindAddress: String, port: Int): PackHostServer {
            val address = InetSocketAddress(InetAddress.getByName(bindAddress), port)
            val server = HttpServer.create(address, 0)
            val executor = Executors.newVirtualThreadPerTaskExecutor()
            val host = PackHostServer(server, executor)
            server.executor = executor
            server.createContext("/") { exchange ->
                // A dropped client connection is the client's business, not an error of ours.
                try {
                    host.handle(exchange)
                } catch (_: IOException) {
                }
            }
            server.start()
            return host
        }

        fun sha1Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
