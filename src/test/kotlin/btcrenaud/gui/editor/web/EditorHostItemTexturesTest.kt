package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.reader.DirectoryPackFiles
import btcrenaud.gui.resourcepack.reader.PackFiles
import btcrenaud.gui.resourcepack.reader.PackItemHint
import btcrenaud.gui.resourcepack.reader.PackItemId
import btcrenaud.gui.resourcepack.reader.PackReader
import btcrenaud.gui.resourcepack.reader.PackTestFixtures
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `GET /item-textures?id=` and the `icons.pack-items` capability, against a real host. The reader is a counter over a real
 * pack folder: what the route checks before the reader is asked is what the counter proves, and the size and signature
 * limits are the real ones of the folder source.
 */
class EditorHostItemTexturesTest {

    private val port = ServerSocket(0).use { it.localPort }
    private val http = RawHttp(port)
    private val started = mutableListOf<EditorHost>()
    private val pack: Path = createTempDirectory("omnigui-item-textures")
    private val cap = PackTestFixtures.png(0x884400)

    @AfterTest
    fun stopAll() {
        started.forEach(EditorHost::close)
        pack.toFile().deleteRecursively()
    }

    /** Knows every id of the allowed shape, so that only the route's own checks stand between a request and the files. */
    private class CountingReader(root: Path) : PackReader {
        override val pluginName = "Counting"
        val describeCalls = AtomicInteger()
        private val files = DirectoryPackFiles(root)

        override fun describe(id: PackItemId): PackItemHint {
            describeCalls.incrementAndGet()
            return PackItemHint()
        }

        override fun files(): PackFiles = files
    }

    private fun host(reader: PackReader? = null): EditorHost {
        PackTestFixtures.writeFolder(pack, PackTestFixtures.capPack(cap))
        val packItems = if (reader == null) PackItemIcons.absent() else PackItemIcons(listOf(reader), GlobalThread.Inline)
        val fixture = EditorFixture(packItems = packItems)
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

    private fun item(id: String) = "/item-textures?id=$id"

    // --- Capacity ------------------------------------------------------------------------------------------------

    @Test
    fun `capability - announced after the fixed ones when a reader was found`() {
        host(CountingReader(pack))

        val health = http.send("GET", "/api/health").body

        assertTrue(""""capabilities":["auth.session","assets.upload","menus.test-in-game","states.three-valued","icons.pack-items"]""" in health, health)
    }

    @Test
    fun `capability - absent without a reader, and every id is a 404`() {
        val host = host()
        val session = login(host)

        assertTrue("icons.pack-items" !in http.send("GET", "/api/health").body)
        assertEquals(404, get(item("default:cap"), session).status)
    }

    // --- Cookie, Origin, Host -----------------------------------------------------------------------------------

    @Test
    fun `cookie - no session or a forged one is 401 and the reader is not asked`() {
        val reader = CountingReader(pack)
        host(reader)

        assertEquals(401, get(item("default:cap"), null).status)
        assertEquals(401, get(item("default:cap"), "forged").status)
        assertEquals(0, reader.describeCalls.get())
    }

    @Test
    fun `served - a private png, byte for byte, with the content type and no CORS header`() {
        val reader = CountingReader(pack)
        val host = host(reader)
        val session = login(host)

        val answer = get(item("default:cap"), session)

        assertEquals(200, answer.status)
        assertEquals("image/png", answer.header("Content-Type"))
        assertTrue(answer.header("Cache-Control").orEmpty().startsWith("private"), answer.header("Cache-Control"))
        assertEquals(cap.size.toString(), answer.header("Content-Length"))
        assertNull(answer.header("Access-Control-Allow-Origin"))
        assertEquals("nosniff", answer.header("X-Content-Type-Options"))
    }

    @Test
    fun `origin - a foreign Origin is refused with a valid cookie, the own one is served`() {
        val reader = CountingReader(pack)
        val host = host(reader)
        val session = login(host)

        val foreign = get(item("default:cap"), session, mapOf("Origin" to "http://evil.com"))
        val own = get(item("default:cap"), session, mapOf("Origin" to http.ownOrigin))
        val noCookie = get(item("default:cap"), null, mapOf("Origin" to "http://evil.com"))

        assertEquals(403, foreign.status)
        assertEquals(200, own.status)
        assertEquals(401, noCookie.status)
        assertEquals(1, reader.describeCalls.get(), "only the own-origin request reached the reader")
    }

    @Test
    fun `host - a foreign Host is 421 before anything`() {
        val reader = CountingReader(pack)
        val host = host(reader)
        val session = login(host)

        assertEquals(421, http.send("GET", item("default:cap"), host = "evil.com", headers = cookie(session)).status)
        assertEquals(0, reader.describeCalls.get())
    }

    // --- Hostile ids ---------------------------------------------------------------------------------------------

    @Test
    fun `hostile - traversal, encoded dots and slashes, capitals, bad lengths and shapes are 404 and the reader is never asked`() {
        val reader = CountingReader(pack)
        val host = host(reader)
        val session = login(host)

        listOf(
            "", "cap", "default:", ":cap", "..", "../x:y", "a:../b", "a:b/../c", "a:..%2f..%2fetc", "a:%2e%2e/x", "%2e%2e:x", "a:b%2f..%2fc",
            "Default:cap", "default:Cap", "default%3Acap%0A", "default:cap%00", "a:b%5cc", "a:b\\c", "a:/b", "a:b/", "a:b//c", "a:./b",
            "${"n".repeat(65)}:p", "n:${"p".repeat(129)}", "a:b%3Fx", "a:b:c", "a:b%20c", "C%3A%5Cwindows:x", "a:%C3%A9",
        ).forEach { id -> assertEquals(404, get(item(id), session).status, id) }
        // no id at all, a repeated one, another name
        listOf("/item-textures", "/item-textures?", "/item-textures?name=default:cap", "/item-textures/default:cap", "/item-textures/").forEach { path ->
            assertEquals(404, get(path, session).status, path)
        }

        assertEquals(0, reader.describeCalls.get(), "not one hostile id reached the reader")
    }

    @Test
    fun `hostile - the longest allowed id reaches the reader, one more character does not`() {
        val reader = CountingReader(pack)
        val host = host(reader)
        val session = login(host)

        assertEquals(404, get(item("${"n".repeat(64)}:${"p".repeat(128)}"), session).status)
        assertEquals(1, reader.describeCalls.get())
        assertEquals(404, get(item("${"n".repeat(64)}:${"p".repeat(129)}"), session).status)
        assertEquals(1, reader.describeCalls.get())
    }

    @Test
    fun `hostile - there is no listing`() {
        val reader = CountingReader(pack)
        val host = host(reader)
        val session = login(host)

        listOf("*", "default:*", "default:", "default:c*").forEach { id -> assertEquals(404, get(item(id), session).status, id) }
        assertEquals(0, reader.describeCalls.get())
    }

    // --- Size and signature ----------------------------------------------------------------------------------------

    @Test
    fun `size - an icon of exactly 64 KiB is served, one byte more is a 404`() {
        val signature = cap.copyOf(8)
        PackTestFixtures.writeFolder(
            pack,
            mapOf(
                "assets/ns/textures/item/exact.png" to signature + ByteArray(64 * 1024 - signature.size),
                "assets/ns/textures/item/over.png" to signature + ByteArray(64 * 1024 - signature.size + 1),
            ),
        )
        val host = host(CountingReader(pack))
        val session = login(host)

        assertEquals(200, get(item("ns:exact"), session).status)
        assertEquals(404, get(item("ns:over"), session).status)
    }

    @Test
    fun `signature - bytes that are not a PNG are a 404`() {
        PackTestFixtures.writeFolder(pack, mapOf("assets/ns/textures/item/fake.png" to "<html>not a png</html>".toByteArray()))
        val host = host(CountingReader(pack))
        val session = login(host)

        assertEquals(404, get(item("ns:fake"), session).status)
    }

    @Test
    fun `a file that is not under the pack folder is not reachable by any id`() {
        val outside = pack.resolveSibling("${pack.fileName}-outside.png")
        java.nio.file.Files.write(outside, cap)
        try {
            val host = host(CountingReader(pack))
            val session = login(host)

            assertEquals(404, get(item("${pack.fileName}-outside:x"), session).status)
            assertEquals(404, get(item("a:..%2f${outside.fileName}"), session).status)
        } finally {
            java.nio.file.Files.deleteIfExists(outside)
        }
    }

    private companion object {
        const val TOKEN = "test-token-0123456789-abcdefghijklmnopqrstuvwxyz"
    }
}
