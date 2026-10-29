package btcrenaud.gui.editor.web

import btcrenaud.gui.GuiConstants
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLClassLoader
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteExisting
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One test (or more) per host line of the threat model (L5 plan § 2), against a real host on a loopback port.
 * Each test names the line it proves.
 */
class EditorHostTest {

    private val port = ServerSocket(0).use { it.localPort }
    private val http = RawHttp(port)
    private var now = 1_000_000L
    private val sessions = EditorSessions(clock = { now })
    private val started = mutableListOf<EditorHost>()

    private fun settings(publicBase: String = "http://127.0.0.1:$port") = EditorSettings(
        bind = "127.0.0.1",
        port = port,
        token = AuthToken(TOKEN),
        publicBase = URI(publicBase),
        allowedHostNames = setOf("localhost", "127.0.0.1", "[::1]"),
    )

    private fun host(webRoot: ClassLoader = EMPTY_LOADER, maxInFlight: Int = EditorHost.MAX_IN_FLIGHT_REQUESTS): EditorHost =
        EditorHost(settings(), sessions, SessionRateLimiter(clock = { now }), webRoot, maxInFlight).also { it.start(); started += it }

    /** Bounded wait for an outcome the server reaches on its own threads. */
    private fun eventually(condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + EVENTUALLY_NANOS
        while (System.nanoTime() < deadline) if (condition()) return true
        return false
    }

    @AfterTest
    fun stopAll() = started.forEach(EditorHost::close)

    private fun codeOf(link: String): String = link.substringAfter("#${EditorNames.LINK_CODE_KEY}=")

    private fun login(host: EditorHost): String =
        assertNotNull(http.post("/api/session", """{"code":"${codeOf(host.issueLink())}"}""").sessionCookie)

    // --- Lien de connexion -------------------------------------------------------------------------------------

    @Test
    fun `link - the code travels in the fragment of the public url`() {
        val link = host().issueLink()
        assertTrue(link.startsWith("http://127.0.0.1:$port/#code="), link)
        assertEquals(43, codeOf(link).length, "256 bits in unpadded base64url")
    }

    @Test
    fun `link - a valid code opens a session with an HttpOnly SameSite=Strict cookie on Path=slash`() {
        val host = host()
        val answer = http.post("/api/session", """{"code":"${codeOf(host.issueLink())}"}""")
        assertEquals(200, answer.status)
        val cookie = answer.all("Set-Cookie").single()
        assertTrue(cookie.startsWith("omnigui_session="), cookie)
        listOf("HttpOnly", "SameSite=Strict", "Path=/", "Max-Age=43200").forEach { assertTrue(it in cookie, "$it in $cookie") }
        assertFalse("Secure" in cookie, "no Secure flag over plain http")
        assertEquals("""{"status":"ok","api":1,"authenticated":true,"capabilities":["auth.session"]}""", answer.body)
    }

    @Test
    fun `link - a GET carrying the code sets no cookie and does not consume it`() {
        val host = host()
        val code = codeOf(host.issueLink())
        listOf("/?code=$code", "/api/session?code=$code", "/api/health?code=$code", "/#code=$code").forEach { path ->
            val answer = http.send("GET", path)
            assertTrue(answer.all("Set-Cookie").isEmpty(), "GET $path set a cookie")
        }
        assertEquals(200, http.post("/api/session", """{"code":"$code"}""").status, "the code survived the GETs")
    }

    @Test
    fun `link - a code is single use`() {
        val host = host()
        val code = codeOf(host.issueLink())
        assertEquals(200, http.post("/api/session", """{"code":"$code"}""").status)
        val second = http.post("/api/session", """{"code":"$code"}""")
        assertEquals(401, second.status)
        assertNull(second.sessionCookie)
    }

    @Test
    fun `link - an expired code is refused`() {
        val host = host()
        val code = codeOf(host.issueLink())
        now += EditorSessions.CODE_LIFETIME_MILLIS
        assertEquals(401, http.post("/api/session", """{"code":"$code"}""").status)
    }

    @Test
    fun `link - an unknown code and a malformed body are refused`() {
        host()
        assertEquals(401, http.post("/api/session", """{"code":"AAAA"}""").status)
        assertEquals(400, http.post("/api/session", """{"code":"a","token":"b"}""").status)
        assertEquals(400, http.post("/api/session", """["code"]""").status)
        assertEquals(400, http.post("/api/session", """{"code":42}""").status)
        assertEquals(400, http.post("/api/session", "{").status)
    }

    // --- Jeton long ----------------------------------------------------------------------------------------------

    @Test
    fun `token - the long token opens a session through POST only`() {
        host()
        assertEquals(401, http.post("/api/session", """{"token":"wrong-$TOKEN"}""").status)
        assertNotNull(http.post("/api/session", """{"token":"$TOKEN"}""").sessionCookie)
    }

    @Test
    fun `token - a token in the query string is ignored`() {
        host()
        val health = http.send("GET", "/api/health?token=$TOKEN")
        assertTrue(""""authenticated":false""" in health.body, health.body)
        val (answer, socket) = http.openSocket(http.ownOrigin, cookie = null, path = "/ws?token=$TOKEN")
        socket.close()
        assertEquals(403, answer.status)
    }

    @Test
    fun `token - answers carry Referrer-Policy no-referrer`() {
        host()
        assertEquals("no-referrer", http.send("GET", "/").header("Referrer-Policy"))
    }

    // --- Cookie envoyé depuis un autre port ---------------------------------------------------------------------

    @Test
    fun `cookie - a POST from another port of the same host is refused`() {
        val host = host()
        val answer = http.post("/api/session", """{"code":"${codeOf(host.issueLink())}"}""", origin = "http://127.0.0.1:${port + 1}")
        assertEquals(403, answer.status)
        assertNull(answer.sessionCookie)
    }

    @Test
    fun `cookie - a DELETE from another port is refused and the session survives`() {
        val host = host()
        val session = login(host)
        val answer = http.send(
            "DELETE", "/api/session",
            headers = mapOf("Origin" to "http://127.0.0.1:${port + 1}", EditorNames.REQUEST_HEADER to "1", "Cookie" to "${EditorNames.SESSION_COOKIE}=$session"),
        )
        assertEquals(403, answer.status)
        assertTrue(sessions.isValid(session))
    }

    @Test
    fun `cookie - a modifying request without the request header or without Origin is refused`() {
        val host = host()
        val code = codeOf(host.issueLink())
        val noHeader = http.send(
            "POST", "/api/session",
            headers = mapOf("Origin" to http.ownOrigin, "Content-Type" to "application/json"),
            body = """{"code":"$code"}""".toByteArray(),
        )
        assertEquals(403, noHeader.status)
        assertEquals(403, http.post("/api/session", """{"code":"$code"}""", origin = null).status)
        assertEquals(403, http.post("/api/session", """{"code":"$code"}""", origin = "null").status)
        assertEquals(200, http.post("/api/session", """{"code":"$code"}""").status, "the refused requests did not burn the code")
    }

    @Test
    fun `cookie - DELETE closes the session and clears the cookie`() {
        val host = host()
        val session = login(host)
        val answer = http.send(
            "DELETE", "/api/session",
            headers = mapOf("Origin" to http.ownOrigin, EditorNames.REQUEST_HEADER to "1", "Cookie" to "${EditorNames.SESSION_COOKIE}=$session"),
        )
        assertEquals(204, answer.status)
        assertTrue("Max-Age=0" in answer.all("Set-Cookie").single())
        assertFalse(sessions.isValid(session))
    }

    // --- DNS rebinding ------------------------------------------------------------------------------------------

    @Test
    fun `rebinding - a foreign Host gets 421 everywhere, static files included`() {
        val host = host()
        val session = login(host)
        val cookie = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session")
        listOf("/", "/index.html", "/api/health", "/assets/app.js").forEach {
            assertEquals(421, http.send("GET", it, host = "evil.com:$port", headers = cookie).status, "GET $it")
        }
        val post = http.send(
            "POST", "/api/session", host = "evil.com",
            headers = mapOf("Origin" to "http://evil.com", EditorNames.REQUEST_HEADER to "1"),
            body = """{"token":"$TOKEN"}""".toByteArray(),
        )
        assertEquals(421, post.status)
        val (socket, connection) = http.openSocket("http://evil.com:$port", session, host = "evil.com:$port")
        connection.close()
        assertEquals(421, socket.status)
    }

    @Test
    fun `rebinding - loopback names are accepted, anything else is 421`() {
        host()
        listOf("localhost:$port", "127.0.0.1:$port", "[::1]:$port", "LOCALHOST").forEach {
            assertEquals(200, http.send("GET", "/api/health", host = it).status, it)
        }
        listOf("", "evil.com", "127.0.0.1.evil.com", "localhost:abc", "local host").forEach {
            assertEquals(421, http.send("GET", "/api/health", host = it).status, "Host '$it'")
        }
    }

    // --- CSWSH --------------------------------------------------------------------------------------------------

    @Test
    fun `cswsh - the socket needs the own Origin and a session cookie, checked before the upgrade`() {
        val host = host()
        val session = login(host)
        listOf(
            null to session,
            "http://evil.com" to session,
            "http://127.0.0.1:${port + 1}" to session,
            http.ownOrigin to null,
            http.ownOrigin to "forged",
        ).forEach { (origin, cookie) ->
            val (answer, socket) = http.openSocket(origin, cookie)
            socket.close()
            assertEquals(403, answer.status, "origin=$origin cookie=${cookie != null}")
        }
    }

    @Test
    fun `cswsh - with both, the socket opens and echoes`() {
        val host = host()
        val (answer, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            assertEquals(101, answer.status)
            RawHttp.writeText(it, "hello editor")
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_TEXT, opcode)
            assertEquals("hello editor", String(payload))
        }
    }

    @Test
    fun `cswsh - other spellings of the socket path are refused with a foreign Origin and a valid cookie`() {
        val host = host()
        val session = login(host)
        listOf("//ws", "/%77s", "///ws", "/ws/", "/./ws").forEach { path ->
            val (answer, socket) = http.openSocket("http://evil.com", session, path = path)
            socket.close()
            assertEquals(403, answer.status, path)
        }
    }

    @Test
    fun `cswsh - non-canonical paths are refused even with the own Origin and a valid cookie`() {
        val host = host()
        val session = login(host)
        listOf("//ws", "/%77s", "///ws", "/ws/", "/./ws", "/x/../ws").forEach { path ->
            val (answer, socket) = http.openSocket(http.ownOrigin, session, path = path)
            socket.close()
            assertEquals(404, answer.status, path)
        }
        assertEquals(404, http.send("GET", "//api/health").status)
    }

    @Test
    fun `cswsh - a WebSocket upgrade on any other path still needs the own Origin`() {
        val host = host()
        val session = login(host)
        listOf("/", "/index.html", "/api/health").forEach { path ->
            val (answer, socket) = http.openSocket("http://evil.com", session, path = path)
            socket.close()
            assertEquals(403, answer.status, path)
        }
    }

    @Test
    fun `cswsh - a session closed while its socket is open ends the socket`() {
        val host = host()
        val session = login(host)
        val (_, socket) = http.openSocket(http.ownOrigin, session)
        socket.use {
            sessions.close(session)
            RawHttp.writeText(it, "after logout")
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1008, RawHttp.closeCode(payload))
        }
    }

    // --- Force brute --------------------------------------------------------------------------------------------

    @Test
    fun `brute force - the 11th attempt in a minute from one address is refused with 429`() {
        host()
        repeat(10) { assertEquals(401, http.post("/api/session", """{"token":"guess-$it"}""").status, "attempt ${it + 1}") }
        assertEquals(429, http.post("/api/session", """{"token":"$TOKEN"}""").status)
        now += 60_000L
        assertEquals(200, http.post("/api/session", """{"token":"$TOKEN"}""").status, "the window slid")
    }

    @Test
    fun `brute force - forged codes are not limited, so they cannot lock the admin out`() {
        val host = host()
        repeat(40) { assertEquals(401, http.post("/api/session", """{"code":"forged-$it"}""").status, "forged code ${it + 1}") }
        assertEquals(200, http.post("/api/session", """{"code":"${codeOf(host.issueLink())}"}""").status)
    }

    @Test
    fun `brute force - successful token logins are not counted`() {
        host()
        repeat(15) { assertEquals(200, http.post("/api/session", """{"token":"$TOKEN"}""").status, "login ${it + 1}") }
    }

    @Test
    fun `bounds - requests beyond the in-flight limit get 503 until one ends, statics and health hold no permit`() {
        val host = host(maxInFlight = 1)
        val (answer, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            assertEquals(101, answer.status)
            assertEquals(503, http.post("/api/session", """{"code":"x"}""").status, "the open socket holds the only permit")
            assertEquals(200, http.send("GET", "/api/health").status, "health answers from memory without a permit")
            assertEquals(200, http.send("GET", "/").status, "so do the static files")
        }
        assertTrue(eventually { http.post("/api/session", """{"code":"x"}""").status == 401 }, "the permit came back when the socket closed")
    }

    @Test
    fun `bounds - 64 POST without a body block neither a static GET nor the POST of another address group`() {
        val host = host()
        val stalled = List(EditorHost.MAX_IN_FLIGHT_REQUESTS) { http.stalledPost() }
        try {
            assertEquals(200, http.send("GET", "/").status, "a static file is served while the permits are held")
            assertEquals(200, http.send("GET", "/api/health").status)
            val otherGroup = http.post("/api/session", """{"code":"${codeOf(host.issueLink())}"}""", from = OTHER_GROUP)
            assertEquals(200, otherGroup.status, "another address group still signs in")
        } finally {
            val answers = stalled.map { socket -> socket.use { http.readStatus(it) } }
            assertTrue(answers.all { it == 408 || it == 503 }, "every stalled request ends with 408 or 503: $answers")
            assertTrue(408 in answers && 503 in answers, "some were admitted and timed out (408), the rest were refused (503): $answers")
        }
    }

    @Test
    fun `bounds - one address group holds at most 8 body-reading requests, the 9th gets 503`() {
        host()
        val stalled = List(EditorHost.MAX_IN_FLIGHT_PER_GROUP) { http.stalledPost() }
        try {
            assertTrue(
                eventually { http.post("/api/session", """{"code":"x"}""").status == 503 },
                "the group is full once its 8 stalled requests are in",
            )
            assertEquals(401, http.post("/api/session", """{"code":"x"}""", from = OTHER_GROUP).status)
        } finally {
            stalled.forEach(Socket::close)
        }
        assertTrue(eventually { http.post("/api/session", """{"code":"x"}""").status == 401 }, "the group's permits came back")
    }

    @Test
    fun `bounds - a body that does not come in about two seconds ends with 408`() {
        host()
        val started = System.nanoTime()
        http.stalledPost().use { assertEquals(408, http.readStatus(it)) }
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertTrue(seconds < 4.5, "took $seconds s")
    }

    // --- JSON et trames -----------------------------------------------------------------------------------------

    @Test
    fun `bounds - a session body over the limit is refused with 413`() {
        host()
        val big = """{"token":"${"x".repeat(EditorHost.MAX_SESSION_BODY_BYTES)}"}"""
        assertEquals(413, http.post("/api/session", big).status)
    }

    @Test
    fun `bounds - a socket frame over MAX_FRAME_PAYLOAD closes the socket with 1009 before its payload is read`() {
        val host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            RawHttp.announceText(it, GuiConstants.MAX_FRAME_PAYLOAD + 1L)
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1009, RawHttp.closeCode(payload))
        }
    }

    // --- Front servi ----------------------------------------------------------------------------------------------

    @Test
    fun `front - every answer carries the strict CSP and nosniff, rejections included`() {
        host()
        listOf(
            http.send("GET", "/"),
            http.send("GET", "/api/health"),
            http.send("GET", "/missing.js"),
            http.send("GET", "/", host = "evil.com"),
            http.post("/api/session", "{}", origin = "http://evil.com"),
        ).forEach { answer ->
            val csp = assertNotNull(answer.header("Content-Security-Policy"), "status ${answer.status}")
            listOf("default-src 'self'", "connect-src 'self'", "frame-ancestors 'none'", "object-src 'none'").forEach {
                assertTrue(it in csp, "$it in $csp")
            }
            assertEquals("nosniff", answer.header("X-Content-Type-Options"))
        }
    }

    @Test
    fun `front - without a bundled front the root serves a minimal page without script`() {
        host()
        val page = http.send("GET", "/")
        assertEquals(200, page.status)
        assertTrue(page.header("Content-Type")!!.startsWith("text/html"))
        assertFalse("<script" in page.body)
    }

    @Test
    fun `front - static files come from omnigui-editor in the jar, traversal and hidden files are 404`() {
        val root = createTempDirectory("omnigui-web")
        root.resolve("omnigui-editor/assets").createDirectories()
        root.resolve("omnigui-editor/index.html").writeText("<!doctype html><title>front</title>")
        root.resolve("omnigui-editor/assets/app.js").writeText("console.log(1)")
        root.resolve("omnigui-editor/.env").writeText("SECRET=1")
        root.resolve("secret.txt").writeText("outside omnigui-editor/")
        URLClassLoader(arrayOf(root.toUri().toURL()), null).use { loader ->
            host(loader)
            assertEquals("<!doctype html><title>front</title>", http.send("GET", "/").body)
            assertEquals("text/javascript", http.send("GET", "/assets/app.js").header("Content-Type")?.substringBefore(';'))
            listOf(
                "/../secret.txt", "/%2e%2e/secret.txt", "/assets/../../secret.txt", "/.env", "/assets/%2E%2E/x",
                "/omnigui-editor/index.html", "/secret.txt",
            ).forEach {
                assertEquals(404, http.send("GET", it).status, it)
            }
        }
    }

    @Test
    fun `front - static files are read once at start, from the jar as well`() {
        val jar = createTempDirectory("omnigui-jar").resolve("front.jar")
        JarOutputStream(jar.outputStream()).use { out ->
            out.putNextEntry(JarEntry("${EditorHost.FRONT_ROOT}/index.html"))
            out.write("<!doctype html><title>jar front</title>".toByteArray())
            out.putNextEntry(JarEntry("web/index.html"))
            out.write("another extension's page".toByteArray())
        }
        URLClassLoader(arrayOf(jar.toUri().toURL()), null).use { loader -> host(loader) }
        jar.deleteExisting()
        assertEquals("<!doctype html><title>jar front</title>", http.send("GET", "/").body, "served from memory once the jar is gone")
        assertEquals(404, http.send("GET", "/web/index.html").status)
    }

    @Test
    fun `front - unknown static paths are 404`() {
        host()
        listOf("/app.js", "/assets/app.js", "/index.htm").forEach { assertEquals(404, http.send("GET", it).status, it) }
    }

    @Test
    fun `front - health lists exactly what is served, and the legacy routes do not exist`() {
        val host = host()
        assertEquals("""{"status":"ok","api":1,"authenticated":false,"capabilities":["auth.session"]}""", http.send("GET", "/api/health").body)
        val session = login(host)
        val health = http.send("GET", "/api/health", headers = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session"))
        assertTrue(""""authenticated":true""" in health.body)
        assertEquals("no-store", health.header("Cache-Control"))
        listOf("/api/debug", "/pack.zip", "/pack.sha1", "/gui-config.js").forEach {
            assertEquals(404, http.send("GET", it).status, it)
        }
    }

    // --- Rechargement ---------------------------------------------------------------------------------------------

    @Test
    fun `reload - stop and restart three times on the same port, then the port is free`() {
        repeat(3) { round ->
            EditorHost(settings(), webRoot = EMPTY_LOADER).use { host ->
                host.start()
                assertEquals(200, http.send("GET", "/api/health").status, "round $round")
            }
        }
        // Closed on return: anything else can bind the port right away.
        ServerSocket(port).close()
    }

    @Test
    fun `reload - sessions do not survive a restart`() {
        val first = host()
        val session = login(first)
        first.close()
        EditorHost(settings(), webRoot = EMPTY_LOADER).use { second ->
            second.start()
            val health = http.send("GET", "/api/health", headers = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session"))
            assertTrue(""""authenticated":false""" in health.body)
        }
    }

    @Test
    fun `reload - a start on a busy port throws, and the same host starts once the port is free`() {
        val host = EditorHost(settings(), webRoot = EMPTY_LOADER).also { started += it }
        ServerSocket(port, 0, java.net.InetAddress.getByName("127.0.0.1")).use {
            assertFailsWith<Exception> { host.start() }
        }
        host.start()
        assertEquals(200, http.send("GET", "/api/health").status)
    }

    @Test
    fun `secure cookie - an https public url sets a Secure __Host- cookie, and only that name is read`() {
        val host = EditorHost(settings(publicBase = "https://editor.example.com"), sessions, webRoot = EMPTY_LOADER).also { it.start(); started += it }
        val answer = http.post("/api/session", """{"code":"${codeOf(host.issueLink())}"}""")
        val cookie = answer.all("Set-Cookie").single()
        assertTrue(cookie.startsWith("__Host-omnigui_session="), cookie)
        listOf("Path=/", "; Secure").forEach { assertTrue(it in cookie, "$it in $cookie") }
        assertFalse("Domain" in cookie, cookie)
        assertTrue(host.issueLink().startsWith("https://editor.example.com/#code="))

        val session = assertNotNull(answer.sessionCookie)
        val prefixed = http.send("GET", "/api/health", headers = mapOf("Cookie" to "__Host-omnigui_session=$session"))
        assertTrue(""""authenticated":true""" in prefixed.body, prefixed.body)
        val plain = http.send("GET", "/api/health", headers = mapOf("Cookie" to "omnigui_session=$session"))
        assertTrue(""""authenticated":false""" in plain.body, plain.body)
    }

    private companion object {
        const val TOKEN = "test-token-0123456789-abcdefghijklmnopqrstuvwxyz"
        const val EVENTUALLY_NANOS = 5_000_000_000L

        /** Client source address that is another address group than 127.0.0.1 (the host still sees a loopback client). */
        const val OTHER_GROUP = "127.0.0.2"
        val EMPTY_LOADER = object : ClassLoader(null) {}
    }
}
