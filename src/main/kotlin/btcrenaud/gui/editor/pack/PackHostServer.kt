package btcrenaud.gui.editor.pack

import java.io.IOException
import com.typewritermc.engine.paper.logger
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serves the generated resource pack, and nothing else, over HTTP: `GET`/`HEAD` of `/pack.zip` and
 * `/pack.sha1`. Players download the pack from it; it carries no secret and no editor API (the editor
 * has its own server and its own port).
 *
 * The files served are two in-memory values set by [publish]; no part of the request is ever turned
 * into a path, so there is nothing to traverse. The request target must be exactly one of the two
 * routes: any other is a 404, any other method a 405, and a pack not yet published a 503, all
 * without a body. Requests are not logged.
 *
 * It is a small hand-written server instead of the JDK's `com.sun.net.httpserver` because the latter
 * cannot bound what a client holds open, and the process is a Paper server whose file descriptors
 * the players share. Here:
 * - one thread accepts; a pool of at most [Limits.maxConnections] threads serves; one more connection
 *   (or one more from the same address, see [Limits.maxConnectionsPerIp]) gets a 503 and is closed;
 * - a request is at most [MAX_REQUEST_BYTES] long and must be complete within [Limits.headerTimeoutMillis];
 * - no exchange outlives [Limits.exchangeTimeoutMillis]: a watchdog closes its socket, which also frees
 *   a worker stuck writing to a client that does not read;
 * - one request per connection (`Connection: close`).
 *
 * Even so, it is no web server: put a reverse proxy in front of an exposed port.
 */
class PackHostServer private constructor(
    private val listener: ServerSocket,
    private val limits: Limits,
    private val warn: (String) -> Unit,
    workerThreads: ThreadFactory,
) : AutoCloseable {

    /**
     * What a client may hold. [headerTimeoutMillis] is the time to deliver the whole request, the
     * stricter bound inside [exchangeTimeoutMillis]; [readTimeoutMillis] is the longest silence
     * tolerated between two bytes.
     */
    data class Limits(
        val maxConnections: Int = 64,
        val maxConnectionsPerIp: Int = 8,
        val exchangeTimeoutMillis: Long = 120_000,
        val headerTimeoutMillis: Long = 10_000,
        val readTimeoutMillis: Int = 5_000,
    ) {
        init {
            require(maxConnections >= 1 && maxConnectionsPerIp >= 1) { "connection limits must be at least 1" }
            require(exchangeTimeoutMillis >= 1 && headerTimeoutMillis >= 1 && readTimeoutMillis >= 1) { "timeouts must be positive" }
        }
    }

    private class Hosted(val zip: ByteArray, val sha1: String)

    @Volatile
    private var hosted: Hosted? = null

    @Volatile
    private var closed = false

    private val slots = Semaphore(limits.maxConnections)
    private val perAddress = ConcurrentHashMap<String, Int>()
    private val open: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    private val workers = ThreadPoolExecutor(
        limits.maxConnections, limits.maxConnections, IDLE_WORKER_SECONDS, TimeUnit.SECONDS,
        // Never holds more than the permits allow: a task is only submitted once it owns a permit.
        LinkedBlockingQueue(), workerThreads,
    ).apply { allowCoreThreadTimeOut(true) }

    private val watchdog = ScheduledThreadPoolExecutor(1, daemonThreads("OmniGUI-PackHost-Watchdog")).apply {
        removeOnCancelPolicy = true
    }

    private val acceptor = daemonThreads("OmniGUI-PackHost-Accept").newThread(::acceptLoop)

    /** The port the server really listens on (the one asked for, unless that was 0). */
    val port: Int get() = listener.localPort

    /** Connections being served right now (those over the limit are not counted: they are refused at once). */
    internal val activeConnections: Int get() = limits.maxConnections - slots.availablePermits()

    /** Serves [zip] from now on; the previous pack is served until this call returns. */
    fun publish(zip: ByteArray) {
        hosted = Hosted(zip, sha1Hex(zip))
    }

    /** SHA-1 (hex) of the pack being served, or null before the first [publish]. */
    fun sha1(): String? = hosted?.sha1

    override fun close() {
        closed = true
        listener.close()
        watchdog.shutdownNow()
        workers.shutdownNow()
        open.forEach(::closeQuietly)
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                listener.accept()
            } catch (_: IOException) {
                // Closed by [close], or out of descriptors: wait a little rather than spin on the failure.
                if (closed) return
                Thread.sleep(ACCEPT_FAILURE_PAUSE_MILLIS)
                continue
            }
            admit(socket)
        }
    }

    /** One accepted connection holding a permit, and the two timers that cut it off. */
    private inner class Exchange(val socket: Socket) {
        private val exchangeDeadline: ScheduledFuture<*> =
            watchdog.schedule({ closeQuietly(socket) }, limits.exchangeTimeoutMillis, TimeUnit.MILLISECONDS)
        private val headerDeadline: ScheduledFuture<*> = watchdog.schedule(
            { closeQuietly(socket) }, minOf(limits.headerTimeoutMillis, limits.exchangeTimeoutMillis), TimeUnit.MILLISECONDS,
        )

        /** The request has arrived: only the exchange deadline is left. */
        fun requestReceived() {
            headerDeadline.cancel(false)
        }

        /** Releases everything the connection held; called once, whatever happened. */
        fun finish() {
            headerDeadline.cancel(false)
            exchangeDeadline.cancel(false)
            release(socket)
        }
    }

    /**
     * Takes the connection if the limits allow, answers 503 and closes it otherwise.
     *
     * Whatever goes wrong after the permit is taken (a thread that cannot be created, say) gives the
     * permit back and is logged without the address; the accepting thread goes on. Only an
     * [OutOfMemoryError] is rethrown, once everything is released: the process is in no state to serve.
     */
    private fun admit(socket: Socket) {
        if (!slots.tryAcquire()) return refuse(socket)
        if (!countAddress(addressGroup(socket.inetAddress))) {
            slots.release()
            return refuse(socket)
        }
        open += socket
        var exchange: Exchange? = null
        try {
            val created = Exchange(socket)
            exchange = created
            workers.execute { serve(created) }
        } catch (_: RejectedExecutionException) {
            // Closed while accepting.
            exchange?.finish() ?: release(socket)
        } catch (failure: Throwable) {
            exchange?.finish() ?: release(socket)
            if (failure is OutOfMemoryError) throw failure
            // A failing log must not end the accepting thread either.
            runCatching { warn("[GUI] The pack server could not serve a connection: $failure") }
        }
    }

    /** Gives back the permit and the per-address count of [socket], and closes it. */
    private fun release(socket: Socket) {
        closeQuietly(socket)
        open -= socket
        perAddress.computeIfPresent(addressGroup(socket.inetAddress)) { _, count -> if (count <= 1) null else count - 1 }
        slots.release()
    }

    private fun countAddress(group: String): Boolean {
        var admitted = false
        perAddress.compute(group) { _, count ->
            val now = count ?: 0
            if (now < limits.maxConnectionsPerIp) {
                admitted = true
                now + 1
            } else {
                now
            }
        }
        return admitted
    }

    private fun serve(exchange: Exchange) {
        val socket = exchange.socket
        try {
            socket.soTimeout = limits.readTimeoutMillis
            socket.tcpNoDelay = true
            val request = readRequestLine(socket.getInputStream())
            exchange.requestReceived()
            val answer = answer(request)
            socket.getOutputStream().write(answer.head)
            // Written apart from the head: the pack is not copied for every download.
            answer.body?.let { socket.getOutputStream().write(it) }
            socket.getOutputStream().flush()
            lingerRead(socket)
        } catch (_: IOException) {
            // A client that dropped, stalled, or was cut off by the watchdog: its business, not an error of ours.
        } finally {
            exchange.finish()
        }
    }

    /**
     * What was asked, from the first line of the request, or why it was refused. The rest of the
     * headers is read to find the end of the request but never interpreted.
     */
    private sealed interface Request {
        data class Line(val method: String, val target: String) : Request
        data object Malformed : Request
        data object TooLarge : Request
    }

    private fun readRequestLine(input: InputStream): Request {
        val buffer = ByteArray(MAX_REQUEST_BYTES)
        var length = 0
        while (true) {
            if (length == buffer.size) return Request.TooLarge
            val read = input.read(buffer, length, buffer.size - length)
            if (read < 0) return Request.Malformed
            length += read
            if (endOfHead(buffer, length - read, length)) break
        }
        val head = String(buffer, 0, length, Charsets.ISO_8859_1)
        val line = head.substringBefore('\n').trimEnd('\r')
        val parts = line.split(' ')
        if (parts.size != 3 || parts.any { it.isEmpty() } || !parts[2].startsWith("HTTP/1.") || line.any { it < ' ' }) return Request.Malformed
        return Request.Line(parts[0], parts[1])
    }

    /** Whether the head is complete, looking only at the bytes from [from] on: the earlier ones were checked. */
    private fun endOfHead(buffer: ByteArray, from: Int, length: Int): Boolean {
        for (i in maxOf(from, 3) until length) {
            if (buffer[i] == LF && buffer[i - 1] == CR && buffer[i - 2] == LF && buffer[i - 3] == CR) return true
        }
        // A bare line feed ends the head for clients that do not send carriage returns.
        for (i in maxOf(from, 1) until length) {
            if (buffer[i] == LF && buffer[i - 1] == LF) return true
        }
        return false
    }

    /** Status line and headers, then the body when there is one. */
    private class Answer(val head: ByteArray, val body: ByteArray? = null)

    private fun answer(request: Request): Answer {
        val line = when (request) {
            Request.Malformed -> return status(400, "Bad Request")
            Request.TooLarge -> return status(431, "Request Header Fields Too Large")
            is Request.Line -> request
        }
        val head = line.method == "HEAD"
        if (!head && line.method != "GET") return status(405, "Method Not Allowed", "Allow: GET, HEAD")
        val type = when (line.target) {
            PackSettings.PACK_PATH -> "application/zip"
            SHA1_PATH -> "text/plain; charset=utf-8"
            else -> return status(404, "Not Found")
        }
        val current = hosted ?: return status(503, "Service Unavailable")
        val body = if (line.target == PackSettings.PACK_PATH) current.zip else current.sha1.toByteArray(Charsets.US_ASCII)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n"
            .toByteArray(Charsets.ISO_8859_1)
        return Answer(header, body.takeUnless { head })
    }

    /** A response with no body. */
    private fun status(code: Int, reason: String, extra: String? = null): Answer = Answer(buildString {
        append("HTTP/1.1 $code $reason\r\n")
        if (extra != null) append(extra).append("\r\n")
        append("Content-Length: 0\r\nConnection: close\r\n\r\n")
    }.toByteArray(Charsets.ISO_8859_1))

    /**
     * Ends the exchange without a reset: closing a socket that still has unread input (a body we did
     * not want) sends an RST that can wipe the response out of the client's buffers before it reads it.
     */
    private fun lingerRead(socket: Socket) {
        socket.shutdownOutput()
        val scrap = ByteArray(LINGER_BYTES)
        var drained = 0
        // One budget for the whole drain: a timeout per read would let a client that sends a byte now
        // and then keep the worker until the exchange deadline.
        val end = System.nanoTime() + LINGER_BUDGET_MILLIS * 1_000_000
        try {
            while (drained < LINGER_BYTES) {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) return
                socket.soTimeout = left.toInt()
                val read = socket.getInputStream().read(scrap, 0, LINGER_BYTES - drained)
                if (read < 0) return
                drained += read
            }
        } catch (_: SocketTimeoutException) {
        }
    }

    /** Refusal of a connection over the limits: sent from the accepting thread, so it must never block. */
    private fun refuse(socket: Socket) {
        try {
            // A few dozen bytes into the empty send buffer of a new connection: this does not wait on the client.
            socket.getOutputStream().write(status(503, "Service Unavailable").head)
        } catch (_: IOException) {
        } finally {
            closeQuietly(socket)
        }
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        const val SHA1_PATH = "/pack.sha1"

        /** Largest request (line and headers) read, in bytes; a longer one is refused with a 431. */
        const val MAX_REQUEST_BYTES = 8 * 1024

        private const val CR = '\r'.code.toByte()
        private const val LF = '\n'.code.toByte()
        private const val IDLE_WORKER_SECONDS = 10L
        private const val ACCEPT_FAILURE_PAUSE_MILLIS = 100L
        /** Longest a connection is kept after its answer, to read what the client still sends. */
        internal const val LINGER_BUDGET_MILLIS = 1_000L
        private const val LINGER_BYTES = 8 * 1024

        /**
         * Starts a server on [bindAddress]:[port] (0 picks a free port).
         *
         * [bindAddress] must be an IP address, never a name: nothing is looked up at startup.
         * Throws [IllegalArgumentException] for anything else, and [IOException] when the address cannot be
         * bound; the caller reports it and goes on without hosting.
         */
        @JvmOverloads
        fun start(bindAddress: String, port: Int, limits: Limits = Limits()): PackHostServer =
            start(bindAddress, port, limits, { logger.warning(it) }, daemonThreads("OmniGUI-PackHost-Worker"))

        /** [start] with the log and the worker threads given, so a test can make thread creation fail. */
        internal fun start(
            bindAddress: String,
            port: Int,
            limits: Limits,
            warn: (String) -> Unit,
            workerThreads: ThreadFactory,
        ): PackHostServer {
            val address = InetSocketAddress(literalAddress(bindAddress), port)
            val listener = ServerSocket()
            try {
                listener.bind(address, limits.maxConnections)
            } catch (failure: IOException) {
                listener.close()
                throw failure
            }
            val host = PackHostServer(listener, limits, warn, workerThreads)
            host.acceptor.start()
            return host
        }

        /**
         * What the per-address limit counts: an IPv4 address by itself, an IPv6 address by its /64 prefix,
         * since one subscriber is routinely given a whole /64 and could otherwise open a connection from
         * each of its addresses.
         */
        internal fun addressGroup(address: InetAddress): String =
            if (address is Inet6Address) address.address.take(8).joinToString("") { "%02x".format(it) } + "/64" else address.hostAddress

        fun sha1Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

        /** [text] as an address, parsed without any name lookup: an IPv4 dotted quad or an IPv6 literal. */
        internal fun literalAddress(text: String): InetAddress {
            val candidate = text.trim().removeSurrounding("[", "]")
            val ipv4 = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})").matchEntire(candidate)
            val ipv4Valid = ipv4 != null && ipv4.groupValues.drop(1).all { it.toInt() <= 255 }
            val ipv6Valid = ':' in candidate && candidate.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
            require(ipv4Valid || ipv6Valid) { "the pack server address must be an IP address, not a name" }
            // With only literal characters, getByName parses and never asks a resolver.
            return try {
                InetAddress.getByName(candidate)
            } catch (failure: java.net.UnknownHostException) {
                throw IllegalArgumentException("the pack server address is not a valid IP address", failure)
            }
        }

        private fun daemonThreads(prefix: String): ThreadFactory {
            val count = AtomicInteger()
            return ThreadFactory { task ->
                Thread(task, "$prefix-${count.incrementAndGet()}").apply { isDaemon = true }
            }
        }
    }
}
