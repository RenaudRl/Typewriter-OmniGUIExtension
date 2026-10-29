package btcrenaud.gui.editor.web

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

/**
 * A raw HTTP/1.1 and WebSocket client for the host tests: unlike the JDK client it can forge `Host`, omit `Origin`
 * and send a frame header announcing a payload it never sends.
 */
internal class RawHttp(private val port: Int) {

    data class Response(val status: Int, val headers: List<Pair<String, String>>, val body: String) {
        fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
        fun all(name: String): List<String> = headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

        /** The session cookie value set by this response (plain or `__Host-` name), or null. */
        val sessionCookie: String?
            get() = all("Set-Cookie").firstOrNull { it.substringBefore('=').removePrefix(EditorNames.HOST_COOKIE_PREFIX) == EditorNames.SESSION_COOKIE }
                ?.substringAfter('=')?.substringBefore(';')?.takeIf { it.isNotEmpty() }
    }

    val ownHost = "127.0.0.1:$port"
    val ownOrigin = "http://127.0.0.1:$port"

    fun send(
        method: String,
        path: String,
        host: String? = ownHost,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray = ByteArray(0),
        from: String? = null,
    ): Response = connect(from).use { socket ->
        writeHead(socket.getOutputStream(), method, path, host, headers + ("Connection" to "close"), body.size)
        socket.getOutputStream().write(body)
        socket.getOutputStream().flush()
        readResponse(socket.getInputStream())
    }

    /** A modifying request as the editor front sends it: own origin, request header, JSON body. */
    fun post(path: String, json: String, origin: String? = ownOrigin, extra: Map<String, String> = emptyMap(), from: String? = null): Response =
        send(
            "POST", path,
            headers = buildMap {
                if (origin != null) put("Origin", origin)
                put(EditorNames.REQUEST_HEADER, "1")
                put("Content-Type", "application/json")
                putAll(extra)
            },
            body = json.toByteArray(),
            from = from,
        )

    /**
     * A valid-looking POST whose body never comes: the head announces [announcedLength] bytes and the connection stays
     * open. The caller closes the socket, or reads the answer with [readStatus].
     */
    fun stalledPost(
        path: String = "/api/session",
        announcedLength: Int = 100,
        from: String? = null,
        extra: Map<String, String> = emptyMap(),
    ): Socket {
        val socket = connect(from)
        val headers = mapOf("Origin" to ownOrigin, EditorNames.REQUEST_HEADER to "1", "Content-Type" to "application/json") + extra
        writeHead(socket.getOutputStream(), "POST", path, ownHost, headers, announcedLength)
        return socket
    }

    /** Status of the answer already on its way on [socket]. */
    fun readStatus(socket: Socket): Int = readResponse(socket.getInputStream()).status

    /** A client socket, bound to the loopback address [from] when given (127.0.0.2 is another address group). */
    private fun connect(from: String?): Socket {
        val socket = Socket()
        socket.soTimeout = TIMEOUT_MILLIS
        if (from != null) socket.bind(InetSocketAddress(InetAddress.getByName(from), 0))
        socket.connect(InetSocketAddress("127.0.0.1", port))
        return socket
    }

    /** Opens a WebSocket; the caller closes the socket. Returns the handshake answer and the open socket. */
    fun openSocket(origin: String?, cookie: String?, path: String = "/ws", host: String = ownHost): Pair<Response, Socket> {
        val socket = Socket("127.0.0.1", port)
        socket.soTimeout = TIMEOUT_MILLIS
        val key = Base64.getEncoder().encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))
        val headers = buildMap {
            put("Upgrade", "websocket")
            put("Connection", "Upgrade")
            put("Sec-WebSocket-Key", key)
            put("Sec-WebSocket-Version", "13")
            if (origin != null) put("Origin", origin)
            if (cookie != null) put("Cookie", "${EditorNames.SESSION_COOKIE}=$cookie")
        }
        writeHead(socket.getOutputStream(), "GET", path, host, headers, 0)
        return readResponse(socket.getInputStream(), readBody = false) to socket
    }

    companion object {
        private const val TIMEOUT_MILLIS = 5_000

        private fun writeHead(out: OutputStream, method: String, path: String, host: String?, headers: Map<String, String>, length: Int) {
            val head = buildString {
                append("$method $path HTTP/1.1\r\n")
                if (host != null) append("Host: $host\r\n")
                headers.forEach { (name, value) -> append("$name: $value\r\n") }
                if (length > 0 || method == "POST") append("Content-Length: $length\r\n")
                append("\r\n")
            }
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }

        private fun readResponse(input: InputStream, readBody: Boolean = true): Response {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val next = input.read()
                check(next >= 0) { "connection closed before the end of the headers: $head" }
                head.append(next.toChar())
            }
            val lines = head.trim().split("\r\n")
            val status = lines.first().split(' ')[1].toInt()
            val headers = lines.drop(1).map { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
            if (!readBody) return Response(status, headers, "")
            val length = headers.firstOrNull { it.first.equals("Content-Length", ignoreCase = true) }?.second?.toInt()
            val body = if (length != null) input.readNBytes(length) else input.readBytes()
            return Response(status, headers, String(body, Charsets.UTF_8))
        }

        /** A masked client text frame (payload < 126 bytes). */
        fun writeText(socket: Socket, text: String) {
            val payload = text.toByteArray()
            require(payload.size < 126)
            val mask = byteArrayOf(1, 2, 3, 4)
            val out = socket.getOutputStream()
            out.write(byteArrayOf(0x81.toByte(), (0x80 or payload.size).toByte()) + mask)
            out.write(ByteArray(payload.size) { (payload[it].toInt() xor mask[it % 4].toInt()).toByte() })
            out.flush()
        }

        /** Only the header of a masked text frame announcing [length] bytes: the payload is never sent. */
        fun announceText(socket: Socket, length: Long) {
            val out = socket.getOutputStream()
            out.write(byteArrayOf(0x81.toByte(), (0x80 or 127).toByte()))
            out.write(ByteArray(8) { (length shr (8 * (7 - it))).toByte() })
            out.write(byteArrayOf(1, 2, 3, 4))
            out.flush()
        }

        /** Reads one unmasked server frame: opcode and payload (16-bit and 64-bit lengths included). */
        fun readFrame(socket: Socket): Pair<Int, ByteArray> {
            val input = socket.getInputStream()
            val first = input.read()
            check(first >= 0) { "socket closed" }
            var length = (input.read() and 0x7F).toLong()
            if (length == 126L) length = (input.read().toLong() shl 8) or input.read().toLong()
            else if (length == 127L) length = input.readNBytes(8).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
            return (first and 0x0F) to input.readNBytes(length.toInt())
        }

        /** A masked client frame of any size; [fin] false starts or continues a fragmented message. */
        fun writeFrame(socket: Socket, opcode: Int, fin: Boolean, payload: ByteArray) {
            val mask = byteArrayOf(1, 2, 3, 4)
            val out = socket.getOutputStream()
            out.write(((if (fin) 0x80 else 0) or opcode))
            when {
                payload.size < 126 -> out.write(0x80 or payload.size)
                payload.size < 65_536 -> out.write(byteArrayOf((0x80 or 126).toByte(), (payload.size shr 8).toByte(), payload.size.toByte()))
                else -> {
                    out.write(0x80 or 127)
                    out.write(ByteArray(8) { (payload.size.toLong() shr (8 * (7 - it))).toByte() })
                }
            }
            out.write(mask)
            out.write(ByteArray(payload.size) { (payload[it].toInt() xor mask[it % 4].toInt()).toByte() })
            out.flush()
        }

        /** One text message as the editor front sends it, and the text of the next text frame the server answers. */
        fun writeMessage(socket: Socket, text: String) = writeFrame(socket, OPCODE_TEXT, true, text.toByteArray())
        fun readText(socket: Socket): String = readFrame(socket).let { (opcode, payload) ->
            check(opcode == OPCODE_TEXT) { "opcode $opcode" }
            String(payload, Charsets.UTF_8)
        }

        const val OPCODE_CONTINUATION = 0x0
        const val OPCODE_TEXT = 0x1
        const val OPCODE_CLOSE = 0x8

        fun closeCode(payload: ByteArray): Int = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
    }
}
