package btcrenaud.gui.editor.pack

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.assets.NinePatchAssetGenerator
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
import java.io.ByteArrayInputStream
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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

    /** One page: a compiled title glyph, a `<gui_line>` title, a nine-patch layer and a three-frame viewport. */
    private fun publishPage() {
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
            add("_visual_layers", JsonArray().apply { add(nineLayer()) })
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

    private fun load() = runBlocking { withTimeout(60_000) { GuiPackService.start(plugin()).join() } }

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
    fun `the config defaults host nothing and send nothing`() {
        val defaults = btcrenaud.gui.GuiConfigEntry()
        assertFalse(defaults.packHostingEnabled, "opening a port is the admin's decision")
        assertEquals("", defaults.packPublicUrl)
    }

    @Test
    fun `the config picks the pack provider automatically and never rebuilds the pack plugin by default`() {
        val defaults = btcrenaud.gui.GuiConfigEntry()
        assertEquals(PackProviderChoice.AUTO, defaults.packProvider)
        assertFalse(defaults.packRebuildAutomatically, "a rebuild sends the pack again to every player online")
        assertFalse(PackSettings.from(null, dataFolder) {}.rebuildAutomatically)

        val settings = PackSettings.from(btcrenaud.gui.GuiConfigEntry(packProvider = PackProviderChoice.NEXO, packRebuildAutomatically = true), dataFolder) {}
        assertEquals(PackProviderChoice.NEXO, settings.provider)
        assertTrue(settings.rebuildAutomatically)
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

    private fun loadWith(carrier: PackCarrier?, automatic: Boolean = true) = runBlocking {
        withTimeout(60_000) {
            GuiPackService.start(plugin(), { carrier }, { _, command -> commands += command }) { it.copy(rebuildAutomatically = automatic) }.join()
        }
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
