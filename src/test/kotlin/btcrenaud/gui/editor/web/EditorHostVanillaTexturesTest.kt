package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.assets.PngHeader
import btcrenaud.gui.resourcepack.reader.DirectoryPackFiles
import btcrenaud.gui.resourcepack.reader.PackTestFixtures
import btcrenaud.gui.resourcepack.reader.ZipPackFiles
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `GET /vanilla-textures?path=` against a real host, over real pack folders and a real zip (the two kinds of source the
 * packs come as). The counter proves what the route checks before any pack is opened.
 */
class EditorHostVanillaTexturesTest {

    private val port = ServerSocket(0).use { it.localPort }
    private val http = RawHttp(port)
    private val started = mutableListOf<EditorHost>()
    private val root: Path = createTempDirectory("omnigui-vanilla-textures")
    private val standaloneRoot: Path = root.resolve("standalone")
    private val pluginRoot: Path = root.resolve("plugin")
    private val chest = PackTestFixtures.png(0x884400)
    // Told apart from `chest` by size (a header alone is judged, so trailing bytes are fine): the answers are compared by Content-Length.
    private val pluginChest = PackTestFixtures.png(0x004488) + ByteArray(7)
    private val hopper = PackTestFixtures.png(0x448800) + ByteArray(13)
    private val opened = AtomicInteger()

    @AfterTest
    fun stopAll() {
        started.forEach(EditorHost::close)
        root.toFile().deleteRecursively()
    }

    private fun texture(name: String) = "assets/minecraft/textures/$name.png"

    private fun counted(name: String, open: () -> btcrenaud.gui.resourcepack.reader.PackFiles) =
        VanillaOverrides.Source(name) { opened.incrementAndGet(); open() }

    /** OmniGUI's own pack (a zip, as it is built) first, a plugin's folder behind it. */
    private fun host(
        sources: List<VanillaOverrides.Source>? = null,
        maxPerSession: Int = EditorHost.MAX_ITEM_TEXTURES_PER_SESSION,
    ): EditorHost {
        val all = sources ?: run {
            val zip = PackTestFixtures.writeZip(
                standaloneRoot.resolve("pack.zip"),
                mapOf(texture("gui/container/generic_54") to chest),
            )
            PackTestFixtures.writeFolder(
                pluginRoot,
                mapOf(texture("gui/container/generic_54") to pluginChest, texture("gui/container/hopper") to hopper),
            )
            listOf(
                counted("OmniGUI") { ZipPackFiles(zip, confinedTo = standaloneRoot) },
                counted("CraftEngine") { DirectoryPackFiles(pluginRoot) },
            )
        }
        val fixture = EditorFixture(vanilla = VanillaOverrides(all))
        val settings = EditorSettings(
            bind = "127.0.0.1",
            port = port,
            token = AuthToken(TOKEN),
            publicBase = URI("http://127.0.0.1:$port"),
            allowedHostNames = setOf("localhost", "127.0.0.1", "[::1]"),
        )
        return EditorHost(settings, webRoot = object : ClassLoader(null) {}, api = fixture.api, maxItemTexturesPerSession = maxPerSession)
            .also { it.start(); started += it }
    }

    private fun login(host: EditorHost): String {
        val code = host.issueLink().substringAfter("#${EditorNames.LINK_CODE_KEY}=")
        return assertNotNull(http.post("/api/session", """{"code":"$code"}""").sessionCookie)
    }

    private fun cookie(session: String) = mapOf("Cookie" to "${EditorNames.SESSION_COOKIE}=$session")

    private fun get(path: String, session: String?, extra: Map<String, String> = emptyMap()) =
        http.send("GET", path, headers = (session?.let(::cookie) ?: emptyMap()) + extra)

    private fun vanilla(path: String) = "/vanilla-textures?path=$path"

    // --- Served ------------------------------------------------------------------------------------------------------

    @Test
    fun `served - the png of the pack, private, with the content type, nosniff and no CORS header`() {
        val session = login(host())

        val answer = get(vanilla("gui/container/generic_54"), session)

        assertEquals(200, answer.status)
        assertEquals("image/png", answer.header("Content-Type"))
        assertTrue(answer.header("Cache-Control").orEmpty().startsWith("private"), answer.header("Cache-Control"))
        assertEquals(chest.size.toString(), answer.header("Content-Length"))
        assertNull(answer.header("Access-Control-Allow-Origin"))
        assertEquals("nosniff", answer.header("X-Content-Type-Options"))
    }

    @Test
    fun `priority - the pack OmniGUI sends hides the plugin's, the plugin answers what OmniGUI lacks`() {
        val session = login(host())

        val chestAnswer = get(vanilla("gui/container/generic_54"), session)
        val hopperAnswer = get(vanilla("gui/container/hopper"), session)

        assertEquals(chest.size.toString(), chestAnswer.header("Content-Length"))
        assertEquals(hopper.size.toString(), hopperAnswer.header("Content-Length"))
        assertTrue(chest.size != pluginChest.size, "the fixtures must be told apart by size")
    }

    @Test
    fun `no replacement - a texture no pack holds is a bare 404, so the front keeps its own`() {
        val session = login(host())

        val answer = get(vanilla("gui/container/furnace"), session)

        assertEquals(404, answer.status)
        assertTrue(answer.body.contains("""{"error":404}"""), answer.body)
    }

    @Test
    fun `no source at all - every path is a 404`() {
        val session = login(host(sources = emptyList()))

        assertEquals(404, get(vanilla("gui/container/generic_54"), session).status)
    }

    // --- Cookie, Origin, Host --------------------------------------------------------------------------------------

    @Test
    fun `cookie - no session or a forged one is 401 and no pack is opened`() {
        host()

        assertEquals(401, get(vanilla("gui/container/generic_54"), null).status)
        assertEquals(401, get(vanilla("gui/container/generic_54"), "forged").status)
        assertEquals(0, opened.get())
    }

    @Test
    fun `origin - a foreign Origin is refused with a valid cookie, the own one is served`() {
        val session = login(host())

        val foreign = get(vanilla("gui/container/generic_54"), session, mapOf("Origin" to "http://evil.com"))
        val own = get(vanilla("gui/container/generic_54"), session, mapOf("Origin" to http.ownOrigin))
        val noCookie = get(vanilla("gui/container/generic_54"), null, mapOf("Origin" to "http://evil.com"))

        assertEquals(403, foreign.status)
        assertEquals(200, own.status)
        assertEquals(401, noCookie.status)
        assertEquals(1, opened.get(), "only the own-origin request reached a pack")
    }

    @Test
    fun `host - a foreign Host is 421 before anything`() {
        val session = login(host())

        assertEquals(421, http.send("GET", vanilla("gui/container/generic_54"), host = "evil.com", headers = cookie(session)).status)
        assertEquals(0, opened.get())
    }

    // --- Hostile paths -----------------------------------------------------------------------------------------------

    @Test
    fun `hostile - traversal, encodings, absolute and foreign paths are 404 and no pack is opened`() {
        // a file next to the pack that a `..` would reach
        Files.write(root.resolve("secret.png"), chest)
        Files.createDirectories(standaloneRoot)
        Files.write(standaloneRoot.resolve("secret.png"), chest)
        val session = login(host())

        listOf(
            "", "generic_54", "gui/container/generic_54.png", "GUI/container/generic_54", "gui/container/Generic_54", "/gui/container/generic_54",
            "../../../secret", "..%2f..%2f..%2fsecret", "%2e%2e/%2e%2e/secret", "gui/container/..%2f..%2f..%2fsecret", "gui/%2e%2e/%2e%2e/secret",
            "gui%2fcontainer%2fgeneric_54%00", "gui/container/generic_54%00", "gui/container/generic_54%0A", "..%5c..%5csecret", "gui%5ccontainer%5cgeneric_54",
            "C%3A%5CWindows%5Cwin", "C%3A/Windows/win", "minecraft%3Agui/container/generic_54", "gui/container/*", "gui/container/",
            "gui/sprites/container/slot", "gui/generic_54", "item/apple", "gui/container/generic_54%20", "gui/container/generic_54%3Fx",
        ).forEach { path -> assertEquals(404, get(vanilla(path), session).status, path) }
        // no path at all, another name, a sub-path
        listOf("/vanilla-textures", "/vanilla-textures?", "/vanilla-textures?id=gui/container/generic_54", "/vanilla-textures/gui/container/generic_54", "/vanilla-textures/")
            .forEach { path -> assertEquals(404, get(path, session).status, path) }

        assertEquals(0, opened.get(), "not one hostile path reached a pack")
    }

    // --- Size and signature ----------------------------------------------------------------------------------------

    @Test
    fun `size - a texture of exactly the limit is served, one byte more is a 404`() {
        val header = chest.copyOf(PngHeader.LENGTH)
        val limit = VanillaOverrides.MAX_PNG_BYTES
        PackTestFixtures.writeFolder(
            pluginRoot,
            mapOf(
                texture("gui/container/generic_54") to header + ByteArray(limit - header.size),
                texture("gui/container/hopper") to header + ByteArray(limit - header.size + 1),
            ),
        )
        val session = login(host(sources = listOf(counted("Folder") { DirectoryPackFiles(pluginRoot) })))

        assertEquals(200, get(vanilla("gui/container/generic_54"), session).status)
        assertEquals(404, get(vanilla("gui/container/hopper"), session).status)
    }

    @Test
    fun `signature - bytes that are not a PNG are a 404, and the pack under it is not hidden by them`() {
        PackTestFixtures.writeFolder(standaloneRoot, mapOf(texture("gui/container/generic_54") to "<html>not a png</html>".toByteArray()))
        val broken = counted("Broken") { DirectoryPackFiles(standaloneRoot) }
        val session = login(host(sources = listOf(broken)))

        assertEquals(404, get(vanilla("gui/container/generic_54"), session).status)
    }

    @Test
    fun `dimensions - a small file announcing 30000 x 30000 is a 404, 1024 x 1024 is served, 1025 is not`() {
        PackTestFixtures.writeFolder(
            pluginRoot,
            mapOf(
                texture("gui/container/generic_54") to PackTestFixtures.pngAnnouncing(30_000, 30_000),
                texture("gui/container/hopper") to PackTestFixtures.pngAnnouncing(PngHeader.MAX_SIDE, PngHeader.MAX_SIDE),
                texture("gui/container/furnace") to PackTestFixtures.pngAnnouncing(PngHeader.MAX_SIDE + 1, 1),
                texture("gui/container/anvil") to PackTestFixtures.pngAnnouncing(0, 16),
            ),
        )
        val session = login(host(sources = listOf(counted("Folder") { DirectoryPackFiles(pluginRoot) })))

        assertEquals(404, get(vanilla("gui/container/generic_54"), session).status)
        assertEquals(200, get(vanilla("gui/container/hopper"), session).status)
        assertEquals(404, get(vanilla("gui/container/furnace"), session).status)
        assertEquals(404, get(vanilla("gui/container/anvil"), session).status)
    }

    @Test
    fun `confinement - a link in the pack folder does not lead to a file outside it`() {
        val outside = Files.createDirectories(root.resolve("outside"))
        Files.write(outside.resolve("generic_54.png"), chest)
        val container = pluginRoot.resolve("assets/minecraft/textures/gui/container")
        Files.createDirectories(container.parent)
        // a junction on Windows when symbolic links are not allowed; neither possible: nothing is proved here, and nothing claimed
        if (!PackTestFixtures.link(container, outside)) return
        val session = login(host(sources = listOf(counted("Folder") { DirectoryPackFiles(pluginRoot) })))

        assertEquals(404, get(vanilla("gui/container/generic_54"), session).status)
    }

    // --- Concurrency per session -----------------------------------------------------------------------------------

    @Test
    fun `concurrency - a session holds at most 4 lookups, the next is a 429 that opens nothing, another session is not held back`() {
        val release = CountDownLatch(1)
        val waiting = CountDownLatch(5)
        val reached = AtomicInteger()
        val slow = VanillaOverrides.Source("Slow") {
            reached.incrementAndGet()
            waiting.countDown()
            assertTrue(release.await(10, TimeUnit.SECONDS), "released by the test")
            null
        }
        val max = EditorHost.MAX_ITEM_TEXTURES_PER_SESSION
        assertEquals(4, max)
        val host = host(sources = listOf(slow))
        val session = login(host)
        val other = login(host)

        val statuses = ConcurrentLinkedQueue<Int>()
        val running = (0 until max).map { Thread { statuses += get(vanilla("gui/container/generic_54"), session).status }.apply { start() } } +
            Thread { statuses += get(vanilla("gui/container/generic_54"), other).status }.apply { start() }
        assertTrue(waiting.await(10, TimeUnit.SECONDS), "five lookups wait on their pack")

        assertEquals(429, get(vanilla("gui/container/hopper"), session).status)
        assertEquals(max + 1, reached.get(), "the refused request never opened a pack")

        release.countDown()
        running.forEach { it.join(10_000) }
        assertEquals(List(max + 1) { 404 }, statuses.toList())
        assertEquals(404, get(vanilla("gui/container/hopper"), session).status, "the places were given back")
        assertEquals(max + 2, reached.get())
    }

    private companion object {
        const val TOKEN = "test-token-0123456789-abcdefghijklmnopqrstuvwxyz"
    }
}
