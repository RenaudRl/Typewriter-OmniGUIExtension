package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.assets.CustomAssetStoreTest
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import javax.imageio.ImageIO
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

    private val fixture = EditorFixture(provider = FakeProvider(textures = mutableMapOf("fake:gui/icon" to png(1, 1))))

    private fun host(webRoot: ClassLoader = EMPTY_LOADER, maxInFlight: Int = EditorHost.MAX_IN_FLIGHT_REQUESTS): EditorHost =
        EditorHost(settings(), sessions, SessionRateLimiter(clock = { now }), webRoot, maxInFlight, api = fixture.api)
            .also { it.start(); started += it }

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
        assertEquals("""{"status":"ok","api":1,"authenticated":true,"capabilities":["auth.session","assets.upload","menus.test-in-game","states.three-valued"]}""", answer.body)
    }

    @Test
    fun `health - announces the three-valued state semantics the front switches on`() {
        host()
        val capabilities = http.send("GET", "/api/health").body
        assertTrue(""""states.three-valued"""" in capabilities, capabilities)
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
    fun `cswsh - with both, the socket opens and a request is answered by the dispatcher`() {
        fixture.seed()
        val host = host()
        val (answer, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            assertEquals(101, answer.status)
            RawHttp.writeMessage(it, """{"id":"7","type":"fetchMenuList"}""")
            val reply = JsonParser.parseString(RawHttp.readText(it)).asJsonObject
            assertEquals("7", reply.get("id").asString)
            assertTrue(reply.get("ok").asBoolean)
            assertEquals("m1", reply.getAsJsonObject("data").getAsJsonArray("data")[0].asJsonObject.getAsJsonArray("entries")[0].asJsonObject.get("entryId").asString)
        }
    }

    @Test
    fun `socket - a broken request is answered with an error and the socket stays open`() {
        val host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            RawHttp.writeMessage(it, "not json")
            assertEquals("Malformed JSON request", JsonParser.parseString(RawHttp.readText(it)).asJsonObject.get("error").asString)
            RawHttp.writeMessage(it, "[".repeat(100_000))
            assertEquals("Request nested too deeply", JsonParser.parseString(RawHttp.readText(it)).asJsonObject.get("error").asString)
            RawHttp.writeMessage(it, """{"id":"1","type":"fetchVanillaOverrides"}""")
            assertTrue(JsonParser.parseString(RawHttp.readText(it)).asJsonObject.get("ok").asBoolean)
        }
    }

    @Test
    fun `socket - a message sent in fragments reaches the dispatcher whole`() {
        val host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        val padding = "x".repeat(20_000)
        val text = """{"id":"frag","type":"fetchVanillaOverrides","payload":{"pad":"$padding"}}""".toByteArray()
        val third = text.size / 3
        socket.use {
            RawHttp.writeFrame(it, RawHttp.OPCODE_TEXT, false, text.copyOfRange(0, third))
            RawHttp.writeFrame(it, RawHttp.OPCODE_CONTINUATION, false, text.copyOfRange(third, 2 * third))
            RawHttp.writeFrame(it, RawHttp.OPCODE_CONTINUATION, true, text.copyOfRange(2 * third, text.size))
            val reply = JsonParser.parseString(RawHttp.readText(it)).asJsonObject
            assertEquals("frag", reply.get("id").asString)
            assertTrue(reply.get("ok").asBoolean)
        }
    }

    @Test
    fun `socket - a message whose fragments add up beyond the limit closes the socket with 1009`() {
        val host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            RawHttp.writeFrame(it, RawHttp.OPCODE_TEXT, false, ByteArray(EditorHost.MAX_MESSAGE_BYTES - 100) { 'a'.code.toByte() })
            RawHttp.writeFrame(it, RawHttp.OPCODE_CONTINUATION, true, ByteArray(1_000) { 'a'.code.toByte() })
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1009, RawHttp.closeCode(payload))
        }
    }

    @Test
    fun `socket - a text that is not UTF-8 closes the socket, it is not decoded into replacement characters`() {
        val host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            RawHttp.writeFrame(it, RawHttp.OPCODE_TEXT, true, byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28, '}'.code.toByte()))
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1007, RawHttp.closeCode(payload))
        }
    }

    @Test
    fun `socket - a publish is answered reloading, and written BEFORE the host stops`() {
        lateinit var host: EditorHost
        fixture.staging.publishBody = {
            // What Typewriter's reload does: the extension stops, and the host with it, before publish() returns.
            withContext(Dispatchers.IO) { host.close() }
            Result.success("never read")
        }
        host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            RawHttp.writeMessage(it, """{"id":"pub","type":"publish"}""")
            val reply = JsonParser.parseString(RawHttp.readText(it)).asJsonObject
            assertEquals("pub", reply.get("id").asString)
            assertTrue(reply.getAsJsonObject("data").get("reloading").asBoolean, reply.toString())
        }
        assertTrue(eventually { runCatching { ServerSocket(port).close() }.isSuccess }, "the host was stopped after the reply")
    }

    @Test
    fun `socket - an image added from another tab is pushed to every open editor`() {
        val host = host()
        val session = login(host)
        val (_, watcher) = http.openSocket(http.ownOrigin, session)
        watcher.use {
            val upload = upload(session, "pushed", png(2, 2))
            assertEquals(200, upload.status, upload.body)
            val push = JsonParser.parseString(RawHttp.readText(it)).asJsonObject
            assertEquals("guiAssetsUpdate", push.get("event").asString)
            val ids = push.getAsJsonObject("data").getAsJsonArray("assets").map { asset -> asset.asJsonObject.get("id").asString }
            assertTrue("standalone:custom/pushed" in ids, ids.toString())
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

    @Test
    fun `cswsh - signing out in another tab ends the open socket of that session at once, without waiting for a request`() {
        val host = host()
        val session = login(host)
        val other = login(host)
        val (_, socket) = http.openSocket(http.ownOrigin, session)
        val (_, kept) = http.openSocket(http.ownOrigin, other)
        socket.use { closed ->
            kept.use {
                val deadline = System.nanoTime() + 5_000_000_000L
                while (fixture.api.hub.connectedCount < 2 && System.nanoTime() < deadline) Thread.sleep(10)
                val answer = http.send(
                    "DELETE", "/api/session",
                    headers = mapOf("Origin" to http.ownOrigin, EditorNames.REQUEST_HEADER to "1", "Cookie" to "${EditorNames.SESSION_COOKIE}=$session"),
                )
                assertEquals(204, answer.status)
                val (opcode, payload) = RawHttp.readFrame(closed)
                assertEquals(RawHttp.OPCODE_CLOSE, opcode)
                assertEquals(1008, RawHttp.closeCode(payload))
                assertEquals(1, fixture.api.hub.connectedCount, "the socket of the other session stays open")
            }
        }
    }

    private fun loginAs(host: EditorHost): String =
        assertNotNull(http.post("/api/session", """{"code":"${codeOf(host.issueLink(EditorFixture.PLAYER))}"}""").sessionCookie)

    @Test
    fun `permission - a player who lost the editor permission loses the socket and the session at the next request`() {
        val host = host()
        val session = loginAs(host)
        val (_, socket) = http.openSocket(http.ownOrigin, session)
        socket.use {
            now += EditorAccess.VERDICT_LIFETIME_MILLIS // the GRANTED verdict of the upgrade has run out
            fixture.access = EditorAccess.Verdict.REVOKED
            RawHttp.writeText(it, """{"id":"a","type":"fetchStatus"}""")
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1008, RawHttp.closeCode(payload))
        }
        assertFalse(sessions.isValid(session))
    }

    @Test
    fun `permission - an offline owner is refused with ownerOffline, keeps the session, and is served again once back`() {
        val host = host()
        val session = loginAs(host)
        fixture.access = EditorAccess.Verdict.OWNER_OFFLINE
        val refused = http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session))
        assertEquals(503, refused.status)
        assertTrue(""""code":"ownerOffline"""" in refused.body, refused.body)
        assertTrue(sessions.isValid(session), "an offline owner keeps the session")
        val (_, socket) = http.openSocket(http.ownOrigin, session)
        socket.use {
            RawHttp.writeText(it, """{"id":"a","type":"fetchStatus"}""")
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1013, RawHttp.closeCode(payload))
        }
        assertTrue(sessions.isValid(session))
        now += EditorAccess.VERDICT_LIFETIME_MILLIS // the OWNER_OFFLINE verdict has run out
        fixture.access = EditorAccess.Verdict.GRANTED
        assertEquals(200, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status)
    }

    @Test
    fun `permission - two close requests make one check, a request after the delay checks again`() {
        val session = loginAs(host())
        val before = fixture.accessChecks.get()

        repeat(2) { assertEquals(200, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status) }
        assertEquals(before + 1, fixture.accessChecks.get(), "the second request reuses the verdict")

        now += EditorAccess.VERDICT_LIFETIME_MILLIS - 1
        http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session))
        assertEquals(before + 1, fixture.accessChecks.get(), "still within the delay")

        now += 1
        http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session))
        assertEquals(before + 2, fixture.accessChecks.get(), "after the delay the check runs again")
    }

    @Test
    fun `permission - an offline owner's verdict is kept too, but an unanswered or revoked one never is`() {
        val session = loginAs(host())
        fixture.access = EditorAccess.Verdict.OWNER_OFFLINE
        val before = fixture.accessChecks.get()
        repeat(2) { assertEquals(503, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status) }
        assertEquals(before + 1, fixture.accessChecks.get(), "OWNER_OFFLINE is kept")

        now += EditorAccess.VERDICT_LIFETIME_MILLIS
        fixture.access = EditorAccess.Verdict.UNKNOWN
        val unknownFrom = fixture.accessChecks.get()
        repeat(2) { assertEquals(503, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status) }
        assertEquals(unknownFrom + 2, fixture.accessChecks.get(), "UNKNOWN is asked again each time")

        // Right after a kept GRANTED, a revocation shows only once the delay is over, then closes the session.
        fixture.access = EditorAccess.Verdict.GRANTED
        assertEquals(200, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status)
        fixture.access = EditorAccess.Verdict.REVOKED
        assertEquals(200, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status, "within the delay")
        now += EditorAccess.VERDICT_LIFETIME_MILLIS
        assertEquals(401, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status)
        assertFalse(sessions.isValid(session))
    }

    @Test
    fun `permission - the image routes refuse a revoked player with 401, and answer 503 while the check cannot run`() {
        val host = host()
        val session = loginAs(host)
        fixture.access = EditorAccess.Verdict.UNKNOWN
        assertEquals(503, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status)
        assertTrue(sessions.isValid(session), "an unanswered check keeps the session")
        fixture.access = EditorAccess.Verdict.REVOKED
        assertEquals(401, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session)).status)
        assertFalse(sessions.isValid(session))
        assertEquals(0, fixture.provider.textureLookups.get())
        // A token session names no player: nothing to revoke.
        val token = assertNotNull(http.post("/api/session", """{"token":"$TOKEN"}""").sessionCookie)
        assertEquals(200, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(token)).status)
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
    fun `bounds - a socket frame over MAX_MESSAGE_BYTES closes the socket with 1009 before its payload is read`() {
        val host = host()
        val (_, socket) = http.openSocket(http.ownOrigin, login(host))
        socket.use {
            RawHttp.announceText(it, EditorHost.MAX_MESSAGE_BYTES + 1L)
            val (opcode, payload) = RawHttp.readFrame(it)
            assertEquals(RawHttp.OPCODE_CLOSE, opcode)
            assertEquals(1009, RawHttp.closeCode(payload))
        }
    }

    // --- Textures et images ---------------------------------------------------------------------------------------

    private fun cookie(session: String) = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session")

    private fun upload(session: String?, id: String, bytes: ByteArray, extra: Map<String, String> = emptyMap(), origin: String? = http.ownOrigin) =
        http.send(
            "POST",
            "/api/assets/custom/$id",
            headers = buildMap {
                if (origin != null) put("Origin", origin)
                put(EditorNames.REQUEST_HEADER, "1")
                put("Content-Type", "image/png")
                if (session != null) putAll(cookie(session))
                putAll(extra)
            },
            body = bytes,
        )

    private val hostileTextureIds = listOf(
        "../etc/passwd", "..", "%2e%2e", "%2e%2e/%2e%2e/secret", "fake:gui/../icon", "FAKE:GUI/ICON", "fake:gui/Icon",
        "a".repeat(65), "", "fake:gui/icon%5C..%5Cx", "fake:gui/icon%00", "fake%20gui", "fake:gui/icon;x",
    )

    @Test
    fun `textures - no session cookie is 401 and no provider is asked`() {
        host()
        assertEquals(401, http.send("GET", "/textures?id=fake:gui/icon").status)
        assertEquals(401, http.send("GET", "/textures?id=fake:gui/icon", headers = cookie("forged")).status)
        assertEquals(0, fixture.provider.textureLookups.get())
    }

    @Test
    fun `textures - a valid id is served as a private png`() {
        val session = login(host())

        val answer = http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session))

        assertEquals(200, answer.status)
        assertEquals("image/png", answer.header("Content-Type"))
        assertTrue(answer.header("Cache-Control")!!.startsWith("private"), answer.header("Cache-Control"))
        assertEquals(1, fixture.provider.textureLookups.get())
        // The id the editor builds (percent encoded) is the same id.
        assertEquals(200, http.send("GET", "/textures?id=fake%3Agui%2Ficon", headers = cookie(session)).status)
    }

    @Test
    fun `textures - an unknown id is 404`() {
        val session = login(host())
        assertEquals(404, http.send("GET", "/textures?id=fake:gui/missing", headers = cookie(session)).status)
        assertEquals(404, http.send("GET", "/textures", headers = cookie(session)).status)
    }

    @Test
    fun `textures - traversal, encoded dots, capitals and 65 characters are 404 and the loader is never called`() {
        val session = login(host())
        hostileTextureIds.forEach { id ->
            val answer = http.send("GET", "/textures?id=$id", headers = cookie(session))
            assertEquals(404, answer.status, "id=$id")
        }
        // The same ids in the path spelling.
        listOf("/textures/../x", "/textures/%2e%2e/x", "//textures?id=fake:gui/icon", "/%74extures?id=fake:gui/icon").forEach { path ->
            assertTrue(http.send("GET", path, headers = cookie(session)).status in setOf(404), path)
        }
        assertEquals(0, fixture.provider.textureLookups.get(), "no loader call for an id that cannot be one")
    }

    @Test
    fun `textures - 64 characters are accepted, 65 are not`() {
        val session = login(host())
        fixture.provider.also { assertEquals(404, http.send("GET", "/textures?id=${"a".repeat(64)}", headers = cookie(session)).status) }
        assertEquals(1, fixture.provider.textureLookups.get(), "64 characters reach the loader (and find nothing)")
        assertEquals(404, http.send("GET", "/textures?id=${"a".repeat(65)}", headers = cookie(session)).status)
        assertEquals(1, fixture.provider.textureLookups.get())
    }

    @Test
    fun `textures - a foreign Origin is refused even with a valid cookie, and no CORS header is ever sent`() {
        val session = login(host())

        val foreign = http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session) + ("Origin" to "http://evil.com"))
        val own = http.send("GET", "/textures?id=fake:gui/icon", headers = cookie(session) + ("Origin" to http.ownOrigin))
        val noCookie = http.send("GET", "/textures?id=fake:gui/icon", headers = mapOf("Origin" to "http://evil.com"))

        assertEquals(403, foreign.status)
        assertEquals(200, own.status)
        assertEquals(401, noCookie.status)
        assertNull(foreign.header("Access-Control-Allow-Origin"))
        assertNull(own.header("Access-Control-Allow-Origin"))
        assertEquals(1, fixture.provider.textureLookups.get())
    }

    @Test
    fun `textures - a foreign Host is 421 before anything`() {
        val session = login(host())
        assertEquals(421, http.send("GET", "/textures?id=fake:gui/icon", host = "evil.com", headers = cookie(session)).status)
    }

    @Test
    fun `custom assets - the cookie is checked in the handler, whatever the spelling of the path`() {
        val session = login(host())
        fixture.customAssets.store("pic", png(2, 2))

        assertEquals(401, http.send("GET", "/assets/custom/pic").status)
        assertEquals(401, http.send("GET", "/assets/custom/pic", headers = cookie("forged")).status)
        assertEquals(200, http.send("GET", "/assets/custom/pic", headers = cookie(session)).status)
        listOf("//assets/custom/pic", "/assets/custom//pic", "/assets/./custom/pic", "/assets/custom/../custom/pic", "/%61ssets/custom/pic").forEach { path ->
            assertTrue(http.send("GET", path).status in setOf(404, 401), "$path without a cookie")
            assertEquals(404, http.send("GET", path, headers = cookie(session)).status, path)
        }
    }

    @Test
    fun `custom assets - a served image is private, a foreign Origin is refused`() {
        val session = login(host())
        fixture.customAssets.store("pic", png(2, 2))

        val ok = http.send("GET", "/assets/custom/pic", headers = cookie(session))
        assertEquals("image/png", ok.header("Content-Type"))
        assertTrue(ok.header("Cache-Control")!!.startsWith("private"))
        assertEquals(403, http.send("GET", "/assets/custom/pic", headers = cookie(session) + ("Origin" to "http://evil.com")).status)
        assertEquals(401, http.send("GET", "/assets/custom/pic", headers = mapOf("Origin" to "http://evil.com")).status)
    }

    @Test
    fun `custom assets - hostile and unknown names are 404`() {
        val session = login(host())
        listOf("..", "%2e%2e", "Pic", "a".repeat(65), "pic.png", "pic%00", "missing", "p%2fq").forEach { name ->
            assertEquals(404, http.send("GET", "/assets/custom/$name", headers = cookie(session)).status, name)
        }
    }

    // --- Envoi d'une image ------------------------------------------------------------------------------------------

    @Test
    fun `upload - without a session the body is never read`() {
        host()
        val started = System.nanoTime()
        http.stalledPost("/api/assets/custom/pic", announcedLength = 1_000).use { assertEquals(401, http.readStatus(it)) }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_500, "answered before the body timeout")
        assertEquals(401, upload(null, "pic", png(2, 2)).status)
        assertEquals(401, upload("forged", "pic", png(2, 2)).status)
        assertTrue(fixture.customAssets.listAssets().isEmpty())
    }

    @Test
    fun `upload - a foreign Origin and a missing request header are refused by the guards`() {
        val session = login(host())
        assertEquals(403, upload(session, "pic", png(2, 2), origin = "http://evil.com").status)
        assertEquals(403, upload(session, "pic", png(2, 2), origin = null).status)
        val noHeader = http.send(
            "POST", "/api/assets/custom/pic",
            headers = mapOf("Origin" to http.ownOrigin, "Content-Type" to "image/png") + cookie(session),
            body = png(2, 2),
        )
        assertEquals(403, noHeader.status)
        assertTrue(fixture.customAssets.listAssets().isEmpty())
    }

    @Test
    fun `upload - the id is 1 to 64 of lowercase letters, digits and underscore`() {
        val session = login(host())
        // A percent-encoded id is not a canonical path: it never reaches the route (404).
        assertEquals(404, upload(session, "a%20b", png(2, 2)).status)
        listOf("Pic", "a-b", "a".repeat(65), "a.b").forEach { id ->
            val answer = upload(session, id, png(2, 2))
            assertEquals(400, answer.status, id)
            assertTrue("INVALID_NAME" in answer.body, answer.body)
        }
        assertEquals(200, upload(session, "a".repeat(64), png(2, 2)).status)
        assertEquals(404, http.send("GET", "/api/assets/custom/", headers = cookie(session)).status)
    }

    @Test
    fun `upload - a valid png is stored, listed and served back`() {
        val session = login(host())

        val answer = upload(session, "my_icon", png(4, 4))

        assertEquals(200, answer.status, answer.body)
        val json = JsonParser.parseString(answer.body).asJsonObject
        assertTrue(json.get("success").asBoolean)
        assertEquals("my_icon", json.get("name").asString)
        assertEquals("standalone:custom/my_icon", json.get("id").asString)
        assertEquals("/assets/custom/my_icon", json.get("previewUrl").asString)
        assertTrue(java.nio.file.Files.isRegularFile(fixture.assetsDir.resolve("custom/my_icon.png")))
        assertEquals(200, http.send("GET", "/assets/custom/my_icon", headers = cookie(session)).status)
    }

    @Test
    fun `upload - leaves an audit line naming the image and the player, and a revoked player uploads nothing`() {
        val session = loginAs(host())
        assertEquals(200, upload(session, "audited", png(2, 2)).status)
        assertTrue("Editor audit: upload entry=audited by=${EditorFixture.PLAYER} result=ok" in fixture.audits, fixture.audits.toString())

        now += EditorAccess.VERDICT_LIFETIME_MILLIS
        fixture.access = EditorAccess.Verdict.REVOKED
        assertEquals(401, upload(session, "late", png(2, 2)).status)
        assertFalse(java.nio.file.Files.exists(fixture.assetsDir.resolve("custom/late.png")))
    }

    @Test
    fun `upload - what is not a png is 415 and nothing is stored`() {
        val session = login(host())
        listOf(ByteArray(0), "GIF89a....................".toByteArray(), ByteArray(10) { 1 }, png(2, 2).copyOf(23), "<svg/>".repeat(10).toByteArray()).forEach { body ->
            val answer = upload(session, "bad", body)
            assertEquals(415, answer.status, "${body.size} bytes")
            assertTrue("NOT_PNG" in answer.body, answer.body)
        }
        assertTrue(fixture.customAssets.listAssets().isEmpty())
    }

    @Test
    fun `upload - an image of 1 x 100000 is 422 on its header, and so is anything over 1024 x 1024`() {
        val session = login(host())

        val tall = upload(session, "tall", png(1, 100_000))
        val wide = upload(session, "wide", png(1025, 1))
        // A header alone, announcing 100000 x 100000, with nothing behind it: refused before the body is waited for.
        val headerOnly = upload(session, "huge", CustomAssetStoreTest.header(100_000, 100_000))

        listOf(tall, wide, headerOnly).forEach {
            assertEquals(422, it.status, it.body)
            assertTrue("BAD_DIMENSIONS" in it.body, it.body)
        }
        assertEquals(200, upload(session, "limit", png(1024, 1)).status)
        assertEquals(listOf("limit.png"), fixture.customAssets.listAssets().map { it.fileName.toString() })
    }

    @Test
    fun `upload - a body announced over 5 MiB is 413 without being read`() {
        val session = login(host())
        val started = System.nanoTime()

        http.stalledPost("/api/assets/custom/big", announcedLength = 5 * 1024 * 1024 + 1, extra = cookie(session)).use {
            assertEquals(413, http.readStatus(it))
        }

        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_500, "answered from the header, not after waiting for the body")
        assertTrue(fixture.customAssets.listAssets().isEmpty())
    }

    @Test
    fun `upload - a png of exactly 5 MiB is accepted`() {
        val session = login(host())
        // Padded by a dropped text chunk before IEND (bytes after IEND are refused): only the size is in question.
        val plain = png(2, 2)
        val padding = 5 * 1024 * 1024 - plain.size - 12
        val body = plain.copyOf(plain.size - 12) + chunk("tEXt", ByteArray(padding)) + chunk("IEND")
        assertEquals(5 * 1024 * 1024, body.size)
        assertEquals(200, upload(session, "exact", body).status)
        // The same size as trailing bytes after IEND (a polyglot) is refused.
        assertEquals(415, upload(session, "trailing", plain + ByteArray(padding + 12)).status)
    }

    private fun chunk(type: String, data: ByteArray = ByteArray(0)): ByteArray {
        val crc = java.util.zip.CRC32().apply { update(type.toByteArray()); update(data) }.value.toInt()
        fun be(value: Int) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
        return be(data.size) + type.toByteArray() + data + be(crc)
    }

    @Test
    fun `upload - a body that never comes ends with 408`() {
        val session = login(host())
        val started = System.nanoTime()
        http.stalledPost("/api/assets/custom/slow", announcedLength = 100, extra = cookie(session)).use { assertEquals(408, http.readStatus(it)) }
        assertTrue((System.nanoTime() - started) / 1_000_000_000.0 < 4.5)
        assertTrue(fixture.customAssets.listAssets().isEmpty())
    }

    @Test
    fun `upload - a second image under a name that normalizes to the same file is 409`() {
        val session = login(host())
        fixture.customAssets.store("a b", png(2, 2))
        val answer = upload(session, "a_b", png(4, 4))
        assertEquals(409, answer.status, answer.body)
        assertTrue("NAME_COLLISION" in answer.body)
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
            assertEquals("same-origin", answer.header("Cross-Origin-Resource-Policy"))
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
        assertEquals("""{"status":"ok","api":1,"authenticated":false,"capabilities":["auth.session","assets.upload","menus.test-in-game","states.three-valued"]}""", http.send("GET", "/api/health").body)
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
            EditorHost(settings(), webRoot = EMPTY_LOADER, api = fixture.api).use { host ->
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
        EditorHost(settings(), webRoot = EMPTY_LOADER, api = fixture.api).use { second ->
            second.start()
            val health = http.send("GET", "/api/health", headers = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session"))
            assertTrue(""""authenticated":false""" in health.body)
        }
    }

    @Test
    fun `reload - a start on a busy port throws, and the same host starts once the port is free`() {
        val host = EditorHost(settings(), webRoot = EMPTY_LOADER, api = fixture.api).also { started += it }
        ServerSocket(port, 0, java.net.InetAddress.getByName("127.0.0.1")).use {
            assertFailsWith<Exception> { host.start() }
        }
        host.start()
        assertEquals(200, http.send("GET", "/api/health").status)
    }

    @Test
    fun `secure cookie - an https public url sets a Secure __Host- cookie, and only that name is read`() {
        val host = EditorHost(settings(publicBase = "https://editor.example.com"), sessions, webRoot = EMPTY_LOADER, api = fixture.api).also { it.start(); started += it }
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
        fun png(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", it)
        }.toByteArray()

        const val TOKEN = "test-token-0123456789-abcdefghijklmnopqrstuvwxyz"
        const val EVENTUALLY_NANOS = 5_000_000_000L

        /** Client source address that is another address group than 127.0.0.1 (the host still sees a loopback client). */
        const val OTHER_GROUP = "127.0.0.2"
        val EMPTY_LOADER = object : ClassLoader(null) {}
    }
}
