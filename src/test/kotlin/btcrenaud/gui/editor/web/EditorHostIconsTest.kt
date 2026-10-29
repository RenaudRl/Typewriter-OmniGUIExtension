package btcrenaud.gui.editor.web

import java.net.ServerSocket
import java.net.URI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `GET /materials/{id}.png` and the `icons.typewriter` capability (L5 plan, line « Icônes C »), against a real host. */
class EditorHostIconsTest {

    private val port = ServerSocket(0).use { it.localPort }
    private val http = RawHttp(port)
    private val started = mutableListOf<EditorHost>()
    private val oak = CountingLoader.png()

    @AfterTest
    fun stopAll() = started.forEach(EditorHost::close)

    private fun host(loader: CountingLoader): EditorHost {
        val fixture = EditorFixture(icons = TypewriterIcons(loader))
        val settings = EditorSettings(
            bind = "127.0.0.1",
            port = port,
            token = AuthToken(TOKEN),
            publicBase = URI("http://127.0.0.1:$port"),
            allowedHostNames = setOf("localhost", "127.0.0.1", "[::1]"),
        )
        return EditorHost(settings, webRoot = object : ClassLoader(null) {}, api = fixture.api).also { it.start(); started += it }
    }

    private fun login(host: EditorHost): String {
        val code = host.issueLink().substringAfter("#${EditorNames.LINK_CODE_KEY}=")
        return assertNotNull(http.post("/api/session", """{"code":"$code"}""").sessionCookie)
    }

    private fun cookie(session: String) = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session")

    private fun get(path: String, session: String?, extra: Map<String, String> = emptyMap()) =
        http.send("GET", path, headers = (session?.let(::cookie) ?: emptyMap()) + extra)

    // --- Capacité ------------------------------------------------------------------------------------------------

    @Test
    fun `capability - announced after the fixed ones when the stone probe succeeds`() {
        host(CountingLoader.withStone())
        val capabilities = http.send("GET", "/api/health").body

        assertTrue(""""capabilities":["auth.session","assets.upload","menus.test-in-game","states.three-valued","icons.typewriter"]""" in capabilities, capabilities)
    }

    @Test
    fun `capability - absent when the probe fails, and nothing is served`() {
        val loader = CountingLoader(mapOf(CountingLoader.icon("oak_planks") to oak))
        val host = host(loader)
        val session = login(host)
        val callsAfterProbe = loader.calls

        val health = http.send("GET", "/api/health").body
        assertTrue(""""capabilities":["auth.session","assets.upload","menus.test-in-game","states.three-valued"]""" in health, health)
        assertEquals(404, get("/materials/oak_planks.png", session).status)
        assertEquals(404, get("/materials/stone.png", session).status)
        assertEquals(callsAfterProbe, loader.calls, "an unavailable source is never asked")
    }

    // --- Cookie, Origin, Host -----------------------------------------------------------------------------------

    @Test
    fun `cookie - no session is 401 and the loader is not asked`() {
        val loader = CountingLoader.withStone("oak_planks" to oak)
        host(loader)
        val callsAfterProbe = loader.calls

        assertEquals(401, get("/materials/oak_planks.png", null).status)
        assertEquals(401, get("/materials/oak_planks.png", "forged").status)
        assertEquals(callsAfterProbe, loader.calls)
    }

    @Test
    fun `served - a private png cached for a day, byte for byte`() {
        val host = host(CountingLoader.withStone("oak_planks" to oak))
        val session = login(host)

        val answer = get("/materials/oak_planks.png", session)

        assertEquals(200, answer.status)
        assertEquals("image/png", answer.header("Content-Type"))
        assertEquals("private, max-age=86400", answer.header("Cache-Control"))
        assertEquals(oak.size.toString(), answer.header("Content-Length"))
        assertEquals(200, get("/materials/stone.png", session).status)
    }

    @Test
    fun `origin - a foreign Origin is refused with a valid cookie, the own one is served, and no CORS header is sent`() {
        val loader = CountingLoader.withStone("oak_planks" to oak)
        val host = host(loader)
        val session = login(host)
        val callsAfterProbe = loader.calls

        val foreign = get("/materials/oak_planks.png", session, mapOf("Origin" to "http://evil.com"))
        val own = get("/materials/oak_planks.png", session, mapOf("Origin" to http.ownOrigin))
        val noCookie = get("/materials/oak_planks.png", null, mapOf("Origin" to "http://evil.com"))

        assertEquals(403, foreign.status)
        assertEquals(200, own.status)
        assertEquals(401, noCookie.status)
        assertNull(foreign.header("Access-Control-Allow-Origin"))
        assertNull(own.header("Access-Control-Allow-Origin"))
        assertEquals(callsAfterProbe + 1, loader.calls, "only the own-origin request reached the loader")
    }

    @Test
    fun `host - a foreign Host is 421 before anything`() {
        val host = host(CountingLoader.withStone("oak_planks" to oak))
        val session = login(host)
        assertEquals(421, http.send("GET", "/materials/oak_planks.png", host = "evil.com", headers = cookie(session)).status)
    }

    // --- Identifiants hostiles -----------------------------------------------------------------------------------

    @Test
    fun `hostile - traversal, encoded dots, capitals, 65 characters and other extensions are 404 and the loader is never called`() {
        val loader = CountingLoader.withStone("oak_planks" to oak)
        val host = host(loader)
        val session = login(host)
        val callsAfterProbe = loader.calls

        listOf(
            "/materials/../etc/passwd", "/materials/..%2f..%2fx.png", "/materials/%2e%2e.png", "/materials/%2e%2e/%2e%2e/x.png",
            "/materials/..png", "/materials/..", "/materials/Stone.png", "/materials/STONE.PNG", "/materials/stone.PNG",
            "/materials/${"a".repeat(65)}.png", "/materials/stone", "/materials/stone.jpg", "/materials/stone.png.png",
            "/materials/stone.webp", "/materials/.png", "/materials/a-b.png", "/materials/a%2fb.png", "/materials/stone%00.png",
            "/materials/stone.png/", "/materials//stone.png", "/materials/a/b.png", "//materials/stone.png", "/%6daterials/stone.png",
            "/materials/%53tone.png",
        ).forEach { path -> assertEquals(404, get(path, session).status, path) }

        assertEquals(callsAfterProbe, loader.calls, "not one hostile id reached the loader")
    }

    @Test
    fun `hostile - there is no listing`() {
        val loader = CountingLoader.withStone("oak_planks" to oak)
        val host = host(loader)
        val session = login(host)
        val callsAfterProbe = loader.calls

        listOf("/materials", "/materials/", "/materials/index.json", "/materials/stone.png/..", "/materials/*.png").forEach { path ->
            assertEquals(404, get(path, session).status, path)
        }
        assertEquals(callsAfterProbe, loader.calls)
    }

    @Test
    fun `hostile - 64 characters reach the loader, 65 do not`() {
        val loader = CountingLoader.withStone()
        val host = host(loader)
        val session = login(host)
        val callsAfterProbe = loader.calls

        assertEquals(404, get("/materials/${"a".repeat(64)}.png", session).status)
        assertEquals(callsAfterProbe + 1, loader.calls)
        assertEquals(404, get("/materials/${"a".repeat(65)}.png", session).status)
        assertEquals(callsAfterProbe + 1, loader.calls)
    }

    private companion object {
        const val TOKEN = "test-token-0123456789-abcdefghijklmnopqrstuvwxyz"
    }
}
