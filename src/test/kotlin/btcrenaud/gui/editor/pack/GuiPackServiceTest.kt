package btcrenaud.gui.editor.pack

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.GuiConstants
import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.assets.NinePatchAssetGenerator
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import btcrenaud.gui.editor.pack.carrier.PackCarrier
import btcrenaud.gui.viewport.FrameSet
import btcrenaud.gui.viewport.ViewportFrames
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bukkit.plugin.Plugin
import java.awt.image.BufferedImage
import org.bukkit.entity.Player
import java.io.ByteArrayInputStream
import java.io.IOException
import java.lang.reflect.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The load of the extension, end to end on a temporary Typewriter data folder: published pages in,
 * a pack on disk out, viewport frames published. Each step the load must take is proven by what it
 * leaves behind, not by a call count.
 */
class GuiPackServiceTest {

    private val dataFolder: Path = createTempDirectory("omnigui-pack-test")
    private val viewportKey = "0a1b2c3d"
    private val glyphChar = String(Character.toChars(0xE123))

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    @AfterTest
    fun cleanUp() {
        GuiPackService.stop()
        ViewportFrames.replace(emptyMap())
        dataFolder.toFile().deleteRecursively()
    }

    private fun nineLayer() = JsonObject().apply {
        addProperty("type", "ninepatch")
        addProperty("src", "standalone:button_default")
        addProperty("width", 20)
        addProperty("height", 12)
    }

    /** One page: a compiled title glyph, a `<gui_line>` title, a nine-patch layer (unless [ninePatch] is off) and a three-frame viewport. */
    private fun publishPage(ninePatch: Boolean = true) {
        val entry = JsonObject().apply {
            addProperty("id", "menu_a")
            add("title", JsonParser.parseString("\"<gui_line:7:left:100:minecraft:default>Hello\""))
            add("_compiled_font_providers", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("file", "gui:font/glyph.png")
                    addProperty("char", glyphChar)
                    addProperty("ascent", 7)
                    addProperty("height", 8)
                })
            })
            if (ninePatch) add("_visual_layers", JsonArray().apply { add(nineLayer()) })
            add("_compiled_viewports", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("key", viewportKey)
                    addProperty("name", "map")
                    addProperty("width", 36)
                    addProperty("height", 36)
                    addProperty("ascent", 30)
                    addProperty("stepX", 18)
                    addProperty("stepY", 18)
                    addProperty("contentWidth", 72)
                    addProperty("contentHeight", 36)
                    add("items", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("asset", "standalone:button_default")
                            addProperty("x", 0)
                            addProperty("y", 0)
                            addProperty("width", 72)
                            addProperty("height", 36)
                        })
                    })
                })
            })
        }
        val pages = dataFolder.resolve("pages").also(Files::createDirectories)
        val page = JsonObject().apply { add("entries", JsonArray().apply { add(entry) }) }
        Files.writeString(pages.resolve("menu.json"), page.toString())

        // The texture the compiled glyph points at, dropped by hand in the font folder.
        val fontDir = dataFolder.resolve("gui/assets/font").also(Files::createDirectories)
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB), "PNG", fontDir.resolve("glyph.png").toFile())
    }

    private fun plugin(): Plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
        if (method.name == "getDataFolder") dataFolder.toFile() else error("unexpected call to Plugin.${method.name}")
    } as Plugin

    private fun load(config: GuiConfigEntry? = null) =
        runBlocking { withTimeout(60_000) { GuiPackService.startWith(plugin(), { config }).join() } }

    /** Hosting on a loopback port, nothing sent to anyone (no public address). */
    private fun hostedOn(port: Int) = GuiConfigEntry(packHostingEnabled = true, packHostingBindAddress = "127.0.0.1", packHostingPort = port)

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun listening(port: Int): Boolean = try {
        Socket("127.0.0.1", port).use { true }
    } catch (_: IOException) {
        false
    }

    private fun get(port: Int, path: String): HttpResponse<ByteArray> =
        HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).build(), HttpResponse.BodyHandlers.ofByteArray())

    private fun zipOf(file: Path): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(Files.readAllBytes(file))).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entries[it.name] = zip.readAllBytes() }
        }
        return entries
    }

    private val packFile: Path get() = dataFolder.resolve("gui/packs/gui-pack.zip")

    @Test
    fun `loading builds the title fonts, the line fonts, the nine-patch bitmaps and the viewport sheets into the pack`() {
        publishPage()

        load()

        val pack = zipOf(packFile)
        assertTrue("pack.mcmeta" in pack)
        assertTrue("assets/gui/font/space.json" in pack, "the shift font is always there")
        assertTrue("assets/gui/font/ascent_7.json" in pack, "GuiFontSet.build: the compiled glyph, by height")
        assertTrue(String(pack.getValue("assets/gui/font/ascent_7.json"), Charsets.UTF_8).contains("gui:font/glyph.png"))
        assertTrue("assets/gui/textures/font/glyph.png" in pack, "the texture of that glyph travels with it")
        assertTrue("assets/gui/font/line/minecraft/default/a7.json" in pack, "GuiFontSet.build: the <gui_line> font at its ascent")
        assertTrue("assets/gui/font/viewport/$viewportKey.json" in pack, "ViewportPack: the dedicated viewport font")
        val sheet = ImageIO.read(ByteArrayInputStream(assertNotNull(pack["assets/gui/textures/viewport/$viewportKey.png"])))
        assertEquals(36 to 108, sheet.width to sheet.height, "three frames of 36 px")
        val ninePatch = NinePatchAssetGenerator.key(nineLayer())
        assertTrue("assets/minecraft/textures/gui/ninepatch/$ninePatch.png" in pack, "NinePatchAssetGenerator.generate: the derived bitmap")
        assertTrue("assets/minecraft/textures/gui/button_default.png" in pack, "the default theme textures")
    }

    @Test
    fun `loading publishes the viewport frames the titles read`() {
        publishPage()
        assertEquals(null, ViewportFrames[viewportKey])

        load()

        val frames = assertNotNull(ViewportFrames[viewportKey], "ViewportFrames.replace was called with the baked frames")
        assertEquals(FrameSet(viewportKey, "map", columns = 3, rows = 1, advances = frames.advances), frames)
        assertEquals(3, frames.advances.size)
    }

    @Test
    fun `open menus are told once the frames are published, not before`() {
        publishPage()
        var framesWhenTold: FrameSet? = null
        var told = 0

        runBlocking {
            withTimeout(60_000) {
                GuiPackService.startWith(plugin(), { null }, onFramesPublished = {
                    told++
                    framesWhenTold = ViewportFrames[viewportKey]
                }).join()
            }
        }

        assertEquals(1, told)
        assertNotNull(framesWhenTold, "a menu repainted by this call must already read the new frames")
    }

    @Test
    fun `a failing notification does not fail the build`() {
        publishPage()

        runBlocking {
            withTimeout(60_000) { GuiPackService.startWith(plugin(), { null }, onFramesPublished = { error("menu gone") }).join() }
        }

        assertTrue(Files.exists(packFile))
    }

    @Test
    fun `the pack carries no Mojang asset, and the line font only points at the client's own texture`() {
        publishPage()

        load()

        val pack = zipOf(packFile)
        assertFalse(pack.keys.any { it.startsWith("assets/minecraft/textures/font/") }, "no font texture of the game: ${pack.keys}")
        assertTrue(pack.keys.all { it == "pack.mcmeta" || it.startsWith("assets/gui/") || it.startsWith("assets/minecraft/textures/gui/") }, pack.keys.toString())
        val line = String(pack.getValue("assets/gui/font/line/minecraft/default/a7.json"), Charsets.UTF_8)
        assertTrue(line.contains("minecraft:font/"), "the derived font references the client's textures instead of embedding them")
    }

    @Test
    fun `a reload that changes nothing leaves the same bytes and does not touch the file`() {
        publishPage()
        load()
        val first = Files.readAllBytes(packFile)
        // A known old time: any rewrite of the file would show.
        val written = FileTime.fromMillis(1_000_000_000_000L).also { Files.setLastModifiedTime(packFile, it) }

        load()

        assertTrue(first.contentEquals(Files.readAllBytes(packFile)), "the zip is reproducible")
        assertEquals(written, Files.getLastModifiedTime(packFile), "an identical pack is not rewritten")
    }

    @Test
    fun `a changed page changes the pack`() {
        publishPage()
        load()
        val before = Files.readAllBytes(packFile)

        Files.delete(dataFolder.resolve("pages/menu.json"))
        load()

        assertFalse(before.contentEquals(Files.readAllBytes(packFile)))
        assertFalse("assets/gui/font/viewport/$viewportKey.json" in zipOf(packFile))
        assertEquals(null, ViewportFrames[viewportKey], "the frames follow the pack")
    }

    @Test
    fun `with no published page the pack is still written, with the shift font`() {
        load()

        assertTrue("assets/gui/font/space.json" in zipOf(packFile))
    }

    @Test
    fun `a failed generation keeps the previous viewport frames`() {
        publishPage()
        load()
        assertNotNull(ViewportFrames[viewportKey])

        // An output path that is a folder cannot be written: the generation fails after the build.
        val settings = PackSettings.from(null, dataFolder) {}.copy(outputZip = dataFolder.resolve("gui/assets"))
        assertEquals(null, GuiPackService.generate(settings, null))

        assertNotNull(ViewportFrames[viewportKey], "titles keep the frames of the pack that is still served")
    }

    @Test
    fun `the generated pack is handed to the host`() {
        publishPage()
        val settings = PackSettings.from(null, dataFolder) {}
        PackHostServer.start("127.0.0.1", 0).use { host ->
            val generated = assertNotNull(GuiPackService.generate(settings, host))

            assertEquals(PackHostServer.sha1Hex(generated.zip), host.sha1())
        }
    }

    @Test
    fun `a second start replaces the first, and stop frees the port`() {
        publishPage()
        val port = freePort()

        load(hostedOn(port))
        assertEquals(port, GuiPackService.hostPort())
        val served = get(port, "/pack.zip")
        assertEquals(200, served.statusCode())
        assertContentEquals(Files.readAllBytes(packFile), served.body(), "the host serves the pack written on disk")
        assertEquals(PackHostServer.sha1Hex(served.body()), String(get(port, "/pack.sha1").body(), Charsets.US_ASCII))

        // The same port again: it can only be bound if the first start's host is gone.
        load(hostedOn(port))
        assertEquals(port, GuiPackService.hostPort(), "the second start hosts on the port the first one released")
        assertEquals(200, get(port, "/pack.zip").statusCode())

        GuiPackService.stop()
        assertNull(GuiPackService.hostPort())
        assertFalse(listening(port), "nothing listens after stop")
        ServerSocket(port).close()
    }

    @Test
    fun `without hosting enabled nothing listens`() {
        load(GuiConfigEntry(packHostingBindAddress = "127.0.0.1", packHostingPort = freePort()))

        assertNull(GuiPackService.hostPort())
    }

    @Test
    fun `a host name as the listen address is refused, the pack is still built`() {
        load(GuiConfigEntry(packHostingEnabled = true, packHostingBindAddress = "localhost", packHostingPort = freePort()))

        assertNull(GuiPackService.hostPort())
        assertTrue("pack.mcmeta" in zipOf(packFile))
    }

    @Test
    fun `a rebuild that fails keeps serving the pack the previous load wrote, with its hash`() {
        publishPage()
        val port = freePort()
        load(hostedOn(port))
        val written = Files.readAllBytes(packFile)

        // A file where the assets folder should be: the next generation fails before it writes anything.
        dataFolder.resolve("gui/assets").toFile().deleteRecursively()
        Files.writeString(dataFolder.resolve("gui/assets"), "not a folder")
        load(hostedOn(port))

        val served = get(port, "/pack.zip")
        assertEquals(200, served.statusCode(), "the new host serves the pack of the failed load")
        assertContentEquals(written, served.body())
        assertEquals(PackHostServer.sha1Hex(written), String(get(port, "/pack.sha1").body(), Charsets.US_ASCII))
        assertContentEquals(written, Files.readAllBytes(packFile), "the file on disk is untouched")
    }

    @Test
    fun `a failed first build with no pack on disk serves nothing`() {
        Files.createDirectories(dataFolder.resolve("gui"))
        Files.writeString(dataFolder.resolve("gui/assets"), "not a folder")
        val port = freePort()

        load(hostedOn(port))

        assertEquals(503, get(port, "/pack.zip").statusCode())
    }

    private fun settings() = PackSettings.from(null, dataFolder) {}

    @Test
    fun `a build that is no longer current writes nothing and publishes nothing`() {
        publishPage()

        assertNull(GuiPackService.generate(settings(), null) { false })

        assertFalse(Files.exists(packFile), "no zip")
        assertNull(ViewportFrames[viewportKey], "no frames")
        assertFalse(Files.exists(dataFolder.resolve("gui/assets/generated")), "not even the asset folders were touched")
    }

    @Test
    fun `a build that becomes stale before the zip is written leaves no zip and no frames`() {
        publishPage()
        var asked = 0

        assertNull(GuiPackService.generate(settings(), null) { ++asked < 2 })

        assertEquals(2, asked, "asked at the start, then again before writing")
        assertFalse(Files.exists(packFile))
        assertNull(ViewportFrames[viewportKey])
    }

    @Test
    fun `a build that becomes stale after the zip is written does not replace the frames`() {
        publishPage()
        var asked = 0

        assertNull(GuiPackService.generate(settings(), null) { ++asked < 4 })

        assertEquals(4, asked, "asked a fourth time before the frames are replaced")
        assertNull(ViewportFrames[viewportKey], "the frames of the superseded build are not published")
    }

    @Test
    fun `a build that becomes stale after the zip is written does not hand the content to the pack plugin`() {
        publishPage()
        val carrier = FakeCarrier()
        var asked = 0

        assertNull(GuiPackService.generate(settings(), null, carrier) { ++asked < 3 })

        assertEquals(3, asked, "asked a third time before the hand-over")
        assertTrue(carrier.published.isEmpty(), "a superseded build leaves the files of the pack plugin to the newer load")
    }

    @Test
    fun `a first build that fails with no pack on disk leaves nobody waiting`() {
        Files.createDirectories(dataFolder.resolve("gui"))
        Files.writeString(dataFolder.resolve("gui/assets"), "not a folder")
        val config = GuiConfigEntry(
            packHostingEnabled = true, packHostingBindAddress = "127.0.0.1", packHostingPort = freePort(),
            packPublicUrl = "http://play.example.com:8083", packSendOnJoin = false,
        )
        val player = UUID.randomUUID()

        val job = whileBuildIsBlocked {
            startHosted(config).also {
                GuiPackService.requestPack(player, com.typewritermc.core.interaction.InteractionContext(emptyMap()))
                assertEquals(1, GuiPackService.waitingCount(), "asked during the build")
            }
        }
        runBlocking { withTimeout(60_000) { job.join() } }

        assertEquals(0, GuiPackService.waitingCount(), "the build failed and nothing is served: the request is dropped")
    }

    @Test
    fun `a build that waited for the lock while a newer one ran does nothing when it gets it`() {
        publishPage()
        val current = AtomicBoolean(true)
        val result = AtomicReference<StandalonePackGenerator.Generated?>()

        val waiter = synchronized(StandalonePackGenerator) {
            val waiter = thread(isDaemon = true) { result.set(GuiPackService.generate(settings(), null) { current.get() }) }
            val deadline = System.nanoTime() + 20_000_000_000L
            while (waiter.state != Thread.State.BLOCKED) {
                if (System.nanoTime() > deadline) fail("the build never reached the lock: ${waiter.state}")
                Thread.sleep(10)
            }
            // A reload arrives while it waits: it is superseded by the time the lock is free.
            current.set(false)
            waiter
        }
        waiter.join(30_000)

        assertFalse(waiter.isAlive)
        assertNull(result.get())
        assertFalse(Files.exists(packFile))
        assertNull(ViewportFrames[viewportKey])
    }

    @Test
    fun `an unreadable assets path fails the generation without throwing, and the pack on disk stays`() {
        publishPage()
        load()
        val before = Files.readAllBytes(packFile)
        dataFolder.resolve("gui/assets").toFile().deleteRecursively()
        Files.writeString(dataFolder.resolve("gui/assets"), "not a folder")

        assertNull(GuiPackService.generate(settings(), null))

        assertContentEquals(before, Files.readAllBytes(packFile))
    }

    @Test
    fun `pack mcmeta declares 1_21_4 up to the highest verified format, for old and new clients`() {
        load()

        val pack = JsonParser.parseString(String(zipOf(packFile).getValue("pack.mcmeta"), Charsets.UTF_8)).asJsonObject.getAsJsonObject("pack")
        assertEquals(46, GuiConstants.PACK_FORMAT)
        assertEquals(GuiConstants.PACK_FORMAT, pack["pack_format"].asInt, "before 1.21.9 the clients read pack_format")
        val supported = pack.getAsJsonObject("supported_formats")
        assertEquals(GuiConstants.PACK_FORMAT, supported["min_inclusive"].asInt)
        assertEquals(GuiConstants.PACK_MAX_FORMAT, supported["max_inclusive"].asInt)
        assertEquals(GuiConstants.PACK_FORMAT, pack["min_format"].asInt, "from 1.21.9 the clients read min_format and max_format")
        assertEquals(GuiConstants.PACK_MAX_FORMAT, pack["max_format"].asInt)
        assertTrue(GuiConstants.PACK_MAX_FORMAT >= 97, "26.3 is resource pack format 97.1")
        assertEquals("OmniGUI resource pack", pack["description"].asString)
    }

    @Test
    fun `a nine-patch bitmap that no layer asks for any more is removed, and does not ship`() {
        publishPage()
        load()
        val bitmap = dataFolder.resolve("gui/assets/ninepatch/${NinePatchAssetGenerator.key(nineLayer())}.png")
        val handMade = dataFolder.resolve("gui/assets/ninepatch/notes.txt").also { Files.writeString(it, "mine") }
        assertTrue(Files.isRegularFile(bitmap))
        assertTrue("assets/minecraft/textures/gui/ninepatch/${bitmap.fileName}" in zipOf(packFile))

        publishPage(ninePatch = false)
        load()

        assertFalse(Files.exists(bitmap), "the orphan is deleted")
        assertFalse("assets/minecraft/textures/gui/ninepatch/${bitmap.fileName}" in zipOf(packFile))
        assertTrue(Files.isRegularFile(handMade), "a file that is not a derived bitmap is left alone")
    }

    @Test
    fun `an unreadable page keeps the nine-patch bitmaps, since its layers are unknown`() {
        publishPage()
        load()
        val bitmap = dataFolder.resolve("gui/assets/ninepatch/${NinePatchAssetGenerator.key(nineLayer())}.png")
        Files.writeString(dataFolder.resolve("pages/menu.json"), "{ not json")

        load()

        assertTrue(Files.isRegularFile(bitmap))
    }

    @Test
    fun `a pack png that is a link leaving the assets folder is not added to the pack`() {
        load()
        val outside = dataFolder.resolve("secret.png").also { ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "PNG", it.toFile()) }
        val link = dataFolder.resolve("gui/assets/pack.png")
        try {
            Files.createSymbolicLink(link, outside)
        } catch (_: IOException) {
            println("symbolic links are not allowed here: the link case is not exercised")
            return
        } catch (_: UnsupportedOperationException) {
            return
        }

        load()

        assertFalse("pack.png" in zipOf(packFile), "the file behind the link is not shipped")
    }

    @Test
    fun `a regular pack png is shipped`() {
        load()
        ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "PNG", dataFolder.resolve("gui/assets/pack.png").toFile())

        load()

        assertTrue("pack.png" in zipOf(packFile))
    }

    @Test
    fun `a pack on disk that differs, in content or in length, is rewritten`() {
        publishPage()
        load()
        val good = Files.readAllBytes(packFile)

        // Same length, one byte different: the cheap size test alone would call it unchanged.
        Files.write(packFile, good.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() })
        load()
        assertContentEquals(good, Files.readAllBytes(packFile), "same size, other bytes")

        Files.write(packFile, good.copyOf(good.size - 1))
        load()
        assertContentEquals(good, Files.readAllBytes(packFile), "other size")
    }

    // A Player cannot be faked here (the Adventure classes it needs are not on the test classpath):
    // what the send action decides on is whether the pack can be delivered at all.
    @Test
    fun `the pack can be sent to players only when it is hosted and has a public address`() {
        load()
        assertFalse(GuiPackService.canDeliver(), "defaults: nothing hosted")

        load(hostedOn(freePort()))
        assertFalse(GuiPackService.canDeliver(), "hosted, but players do not know where to download it")

        load(GuiConfigEntry(packPublicUrl = "http://play.example.com:8083"))
        assertFalse(GuiPackService.canDeliver(), "an address, but nothing hosted")

        // sendOnJoin off: no join listener is registered (that needs a server), the action alone sends.
        load(GuiConfigEntry(
            packHostingEnabled = true, packHostingBindAddress = "127.0.0.1", packHostingPort = freePort(),
            packPublicUrl = "http://play.example.com:8083", packSendOnJoin = false,
        ))
        assertTrue(GuiPackService.canDeliver())
    }

    /** Runs [body] while this thread holds the generator's lock, so a build started inside it cannot get past its start. */
    private fun <T> whileBuildIsBlocked(body: () -> T): T = synchronized(StandalonePackGenerator) { body() }

    private fun startHosted(config: GuiConfigEntry) = GuiPackService.startWith(plugin(), { config })

    private fun awaitTrue(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("timed out: $what")
            Thread.sleep(20)
        }
    }

    @Test
    fun `a send asked while the first build runs is honoured when it ends, even with send on join off`() {
        publishPage()
        val config = GuiConfigEntry(
            packHostingEnabled = true, packHostingBindAddress = "127.0.0.1", packHostingPort = freePort(),
            packPublicUrl = "http://play.example.com:8083", packSendOnJoin = false,
        )
        val asked = java.util.concurrent.CopyOnWriteArrayList<UUID>()
        val player = UUID.randomUUID()
        val before = GuiPackService.playerLookup
        GuiPackService.playerLookup = { asked += it; null }
        try {
            val job = whileBuildIsBlocked {
                startHosted(config).also {
                    GuiPackService.requestPack(player, com.typewritermc.core.interaction.InteractionContext(emptyMap()))
                    assertTrue(asked.isEmpty(), "the build has not ended: nothing is delivered yet")
                }
            }
            runBlocking { withTimeout(60_000) { job.join() } }

            assertEquals(listOf(player), asked.toList(), "the player who asked during the build is served when it ends")
        } finally {
            GuiPackService.playerLookup = before
        }
    }

    @Test
    fun `a reload serves the pack already on disk while it rebuilds, not a 503`() {
        publishPage()
        val port = freePort()
        load(hostedOn(port))
        val onDisk = Files.readAllBytes(packFile)

        val job = whileBuildIsBlocked {
            startHosted(hostedOn(port)).also {
                awaitTrue("the host serves the pack on disk during the rebuild") {
                    try {
                        get(port, "/pack.zip").let { it.statusCode() == 200 && it.body().contentEquals(onDisk) }
                    } catch (_: IOException) {
                        false
                    }
                }
                assertEquals(PackHostServer.sha1Hex(onDisk), String(get(port, "/pack.sha1").body(), Charsets.US_ASCII))
            }
        }
        runBlocking { withTimeout(60_000) { job.join() } }

        assertContentEquals(onDisk, get(port, "/pack.zip").body())
    }

    @Test
    fun `the config defaults host nothing and send nothing`() {
        val defaults = btcrenaud.gui.GuiConfigEntry()
        assertFalse(defaults.packHostingEnabled, "opening a port is the admin's decision")
        assertEquals("", defaults.packPublicUrl)
    }

    @Test
    fun `the config picks the pack provider automatically and rebuilds the pack plugin by default`() {
        val defaults = btcrenaud.gui.GuiConfigEntry()
        assertEquals(PackProviderChoice.AUTO, defaults.packProvider)
        assertTrue(defaults.packRebuildAutomatically, "decision 6 of 18/10: automatic, grouped, can be turned off")
        assertTrue(PackSettings.from(null, dataFolder) {}.rebuildAutomatically)

        val settings = PackSettings.from(btcrenaud.gui.GuiConfigEntry(packProvider = PackProviderChoice.NEXO, packRebuildAutomatically = false), dataFolder) {}
        assertEquals(PackProviderChoice.NEXO, settings.provider)
        assertFalse(settings.rebuildAutomatically)
    }

    // ─── A pack plugin carries the pack ───────────────────────────────────

    private class FakeCarrier(var built: String? = null) : PackCarrier {
        override val name = "Fake"
        override val rebuildCommand = "fake reload pack"
        var openedAt: Path? = null
        var onBuilt: (() -> Unit)? = null
        var closed = false
        val published = mutableListOf<GuiPackContent>()

        override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
            openedAt = zip
            this.onBuilt = onBuilt
        }

        override fun publish(content: GuiPackContent) {
            published += content
        }

        override fun builtFingerprint() = built
        override fun close() {
            closed = true
        }
    }

    private val commands = mutableListOf<String>()

    private fun loadWith(carrier: PackCarrier?, automatic: Boolean = true, config: GuiConfigEntry? = null) = runBlocking {
        withTimeout(60_000) {
            GuiPackService.startWith(
                plugin(), { config },
                selectCarrier = { carrier },
                dispatch = { _, command -> commands += command },
                adjust = { it.copy(rebuildAutomatically = automatic) },
            ).join()
        }
    }

    @Test
    fun `a pack plugin that carries the pack turns the hosting and the sending off`() {
        publishPage()

        val config = GuiConfigEntry(
            packHostingEnabled = true, packHostingBindAddress = "127.0.0.1", packHostingPort = freePort(),
            packPublicUrl = "http://play.example.com:8083",
        )

        loadWith(FakeCarrier(), config = config)

        assertNull(GuiPackService.hostPort(), "nothing listens: the pack plugin distributes the pack")
        assertFalse(GuiPackService.canDeliver())
    }

    @Test
    fun `the pack OmniGUI sends is the one the editor reads for the vanilla textures, unless a pack plugin carries it`() {
        publishPage()

        assertNull(GuiPackService.sentPackZip(), "nothing is running yet")

        load()
        val zip = assertNotNull(GuiPackService.sentPackZip())
        assertTrue(Files.isRegularFile(zip), "the build wrote the zip the players are sent: $zip")
        assertEquals(PackSettings.from(null, dataFolder) { fail(it) }.outputZip, zip)

        loadWith(FakeCarrier())
        assertNull(GuiPackService.sentPackZip(), "the plugin's pack is what players get")

        GuiPackService.stop()
        assertNull(GuiPackService.sentPackZip())
    }

    @Test
    fun `with the automatic rebuild off, as by default, the pack plugin is never asked`() {
        publishPage()

        loadWith(FakeCarrier(), automatic = false)

        assertEquals(emptyList(), commands)
    }

    @Test
    fun `a reload that changes nothing does not ask the pack plugin again, even if its state is unknown`() {
        publishPage()
        loadWith(FakeCarrier())
        commands.clear()

        loadWith(FakeCarrier(built = null))

        assertEquals(emptyList(), commands, "the zip is the one already handed over")
    }

    @Test
    fun `a carrier receives the same content as the Standalone zip, with its stamp, and the frames are published`() {
        publishPage()
        val carrier = FakeCarrier()

        loadWith(carrier)

        assertEquals(packFile, carrier.openedAt, "the carrier is told where the zip is written")
        val content = carrier.published.single()
        val zip = zipOf(packFile)
        assertEquals(content.files.keys.toList(), zip.keys.toList(), "the zip is that content, whoever carries it")
        assertTrue(PackFingerprint.PATH in zip)
        assertEquals(PackFingerprint.of(content.files), String(zip.getValue(PackFingerprint.PATH)))
        assertNotNull(ViewportFrames[viewportKey], "the frames are published once the content is handed over")
    }

    @Test
    fun `new content asks the pack plugin to rebuild, once`() {
        publishPage()

        loadWith(FakeCarrier())

        assertEquals(listOf("fake reload pack"), commands)
    }

    @Test
    fun `a pack plugin whose pack already holds the content is not asked to rebuild`() {
        publishPage()
        loadWith(FakeCarrier())
        commands.clear()
        val stamp = PackFingerprint.readFrom(packFile)

        loadWith(FakeCarrier(built = stamp))

        assertEquals(emptyList(), commands)
    }

    @Test
    fun `changed content after a build asks for a new rebuild`() {
        publishPage()
        val stamp = run { loadWith(FakeCarrier()); PackFingerprint.readFrom(packFile) }
        commands.clear()
        Files.delete(dataFolder.resolve("pages/menu.json"))

        loadWith(FakeCarrier(built = stamp))

        assertEquals(listOf("fake reload pack"), commands)
    }

    @Test
    fun `a stop closes the carrier`() {
        val carrier = FakeCarrier()
        loadWith(carrier)

        GuiPackService.stop()

        assertTrue(carrier.closed)
    }

    @Test
    fun `a build the pack plugin reports without the content does not ask for another rebuild`() {
        publishPage()
        val carrier = FakeCarrier()
        loadWith(carrier)
        assertEquals(1, commands.size)

        carrier.onBuilt!!.invoke() // the plugin built a pack that still lacks our content (built stays null)

        assertEquals(1, commands.size, "reported, not retried")
    }
}
