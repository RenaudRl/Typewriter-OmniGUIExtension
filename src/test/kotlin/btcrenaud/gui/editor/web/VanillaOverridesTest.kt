package btcrenaud.gui.editor.web

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.PngHeader
import btcrenaud.gui.resourcepack.reader.PackFiles
import btcrenaud.gui.resourcepack.reader.PackTestFixtures
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The vanilla menu textures of the server's pack, over in-memory packs: priority, absence, bounds and the fixed allowlist. */
class VanillaOverridesTest {

    init {
        EngineLoggerStub.install()
    }

    private val chest = "gui/container/generic_54"
    private val chestFile = "assets/minecraft/textures/$chest.png"
    private val hopperFile = "assets/minecraft/textures/gui/container/hopper.png"
    private val standalonePng = PackTestFixtures.png(0x111111)
    private val pluginPng = PackTestFixtures.png(0x222222)

    /** A pack held in memory; counts how often it is opened and read, and fails like a damaged archive when told to. */
    private class FakePack(val name: String, val files: Map<String, ByteArray>) {
        val opened = AtomicInteger()
        val reads = AtomicInteger()
        val closed = AtomicInteger()

        @Volatile
        var failure: IOException? = null

        val source = VanillaOverrides.Source(name) {
            opened.incrementAndGet()
            object : PackFiles {
                override fun read(relative: String, maxBytes: Int): ByteArray? {
                    reads.incrementAndGet()
                    failure?.let { throw it }
                    return files[relative]?.takeIf { it.size <= maxBytes }
                }

                override fun close() {
                    closed.incrementAndGet()
                }
            }
        }
    }

    private fun overrides(vararg packs: FakePack) = VanillaOverrides(packs.map { it.source })

    private fun VanillaOverrides.json() = JsonParser.parseString(runBlocking { overridesJson() }).asJsonObject

    private fun VanillaOverrides.keys() = json().getAsJsonObject("overrides").keySet()

    private fun VanillaOverrides.png(path: String) = runBlocking { texture(path) }

    // --- Format and absence --------------------------------------------------------------------------------------

    @Test
    fun `the answer maps the key of the editor to the path of the texture the pack replaces`() {
        val pack = FakePack("OmniGUI", mapOf(chestFile to standalonePng, "assets/minecraft/textures/gui/book.png" to standalonePng))

        val answer = runBlocking { overrides(pack).overridesJson() }

        assertEquals("""{"overrides":{"generic_54.png":"gui/container/generic_54","book.png":"gui/book"},"success":true}""", answer)
    }

    @Test
    fun `a texture no pack replaces is a key absent from the answer, not an error`() {
        val pack = FakePack("OmniGUI", mapOf(chestFile to standalonePng))

        val json = overrides(pack).json()

        assertTrue(json.get("success").asBoolean)
        assertEquals(setOf("generic_54.png"), json.getAsJsonObject("overrides").keySet())
        assertEquals("""{"overrides":{},"success":true}""", runBlocking { VanillaOverrides.absent().overridesJson() })
        assertEquals("""{"overrides":{},"success":true}""", runBlocking { overrides(FakePack("Empty", emptyMap())).overridesJson() })
    }

    @Test
    fun `the keys the front asks for are all answerable`() {
        // model/container.ts is the front's list: a container it gains without a path here would never show the pack's texture.
        val front = Files.readString(Path.of("web", "src", "model", "container.ts"))
        val keys = Regex("""'([a-z0-9_]+\.png)'""").findAll(front).map { it.groupValues[1] }.toSet()

        assertTrue(keys.size >= 17, keys.toString())
        assertEquals(emptySet(), keys - VanillaOverrides.PATH_BY_KEY.keys)
    }

    @Test
    fun `only the path the client reads is looked up, the pre-1_20_2 one repaints nothing`() {
        val pack = FakePack("Old", mapOf("assets/minecraft/textures/gui/generic_54.png" to standalonePng))

        assertEquals(emptySet(), overrides(pack).keys())
        assertNull(overrides(pack).png("gui/generic_54"))
    }

    // --- Priority --------------------------------------------------------------------------------------------------

    @Test
    fun `the first source that holds the texture wins, the next ones fill what it lacks`() {
        val standalone = FakePack("OmniGUI", mapOf(chestFile to standalonePng))
        val plugin = FakePack("CraftEngine", mapOf(chestFile to pluginPng, hopperFile to pluginPng))
        val sources = overrides(standalone, plugin)

        assertContentEquals(standalonePng, sources.png(chest))
        assertContentEquals(pluginPng, sources.png("gui/container/hopper"))
        assertEquals(setOf("generic_54.png", "hopper.png"), sources.keys())
        // reversed, the plugin wins the chest
        assertContentEquals(pluginPng, overrides(plugin, standalone).png(chest))
    }

    @Test
    fun `a texture found by the first source is not looked up in the others`() {
        val standalone = FakePack("OmniGUI", mapOf(chestFile to standalonePng))
        val plugin = FakePack("CraftEngine", mapOf(chestFile to pluginPng))

        overrides(standalone, plugin).png(chest)

        assertEquals(1, standalone.opened.get())
        assertEquals(0, plugin.opened.get())
        assertEquals(standalone.opened.get(), standalone.closed.get(), "a source serves one request, then is closed")
    }

    @Test
    fun `a source with no pack right now is skipped`() {
        val none = VanillaOverrides.Source("OmniGUI") { null }
        val plugin = FakePack("CraftEngine", mapOf(chestFile to pluginPng))

        assertContentEquals(pluginPng, VanillaOverrides(listOf(none, plugin.source)).png(chest))
    }

    @Test
    fun `an unusable file in a higher source does not hide a usable one under it`() {
        val broken = FakePack("OmniGUI", mapOf(chestFile to "<html>not a png</html>".toByteArray()))
        val plugin = FakePack("CraftEngine", mapOf(chestFile to pluginPng))

        assertContentEquals(pluginPng, overrides(broken, plugin).png(chest))
        assertEquals(setOf("generic_54.png"), overrides(broken, plugin).keys())
    }

    @Test
    fun `a PNG whose header is fine but whose image does not decode is passed over, and never served alone`() {
        val locked = FakePack("ItemsAdder", mapOf(chestFile to PackTestFixtures.pngUndecodable()))
        val plugin = FakePack("CraftEngine", mapOf(chestFile to pluginPng))

        assertContentEquals(pluginPng, overrides(locked, plugin).png(chest))
        assertNull(overrides(locked).png(chest))
        assertEquals(emptySet(), overrides(locked).keys())
    }

    // --- Bounds ----------------------------------------------------------------------------------------------------

    @Test
    fun `a PNG announcing more than the side limit is refused, the limit itself is served`() {
        val bomb = PackTestFixtures.pngAnnouncing(30_000, 30_000)
        val edge = PackTestFixtures.pngOfSide(PngHeader.MAX_SIDE)
        val wide = PackTestFixtures.pngAnnouncing(PngHeader.MAX_SIDE + 1, 1)
        val flat = PackTestFixtures.pngAnnouncing(0, 16)
        val pack = FakePack(
            "Pack",
            mapOf(
                chestFile to bomb, hopperFile to edge,
                "assets/minecraft/textures/gui/container/furnace.png" to wide,
                "assets/minecraft/textures/gui/container/anvil.png" to flat,
            ),
        )
        val sources = overrides(pack)

        assertNull(sources.png(chest))
        assertContentEquals(edge, sources.png("gui/container/hopper"))
        assertNull(sources.png("gui/container/furnace"))
        assertNull(sources.png("gui/container/anvil"))
        assertEquals(setOf("hopper.png"), sources.keys())
    }

    @Test
    fun `a texture of exactly the size limit is served, one byte more is not`() {
        val limit = VanillaOverrides.MAX_PNG_BYTES
        val pack = FakePack(
            "Pack",
            mapOf(chestFile to pluginPng + ByteArray(limit - pluginPng.size), hopperFile to pluginPng + ByteArray(limit - pluginPng.size + 1)),
        )
        val sources = overrides(pack)

        assertEquals(limit, sources.png(chest)?.size)
        assertNull(sources.png("gui/container/hopper"))
        assertEquals(setOf("generic_54.png"), sources.keys())
    }

    // --- Allowlist -------------------------------------------------------------------------------------------------

    @Test
    fun `a path that is not one of the fixed ones is never looked up`() {
        val pack = FakePack("Pack", mapOf(chestFile to standalonePng, "assets/secret.png" to standalonePng, "secret.png" to standalonePng))
        val sources = overrides(pack)

        listOf(
            "", "generic_54", "gui/container/generic_54.png", "GUI/container/generic_54", "gui/container/Generic_54", "/gui/container/generic_54",
            "gui/container/generic_54/", "gui//container/generic_54", "./gui/container/generic_54", "gui/container/../container/generic_54",
            "../../../secret", "gui/../../../secret", "..\\..\\secret", "gui\\container\\generic_54", "C:\\Windows\\win", "C:/Windows/win",
            "minecraft:gui/container/generic_54", "gui/container/generic_54\u0000", "gui/container/generic_54%00", "gui/container/*",
            "gui/container/", "gui/sprites/container/slot", "item/apple", "font/default",
        ).forEach { hostile ->
            assertFalse(VanillaOverrides.isAllowed(hostile), "[$hostile] must not be allowed")
            assertNull(sources.png(hostile), "[$hostile] must not resolve")
        }

        assertEquals(0, pack.opened.get(), "not one hostile path reached a pack")
        assertTrue(VanillaOverrides.isAllowed(chest))
    }

    @Test
    fun `every allowed path is a texture of the gui folder of minecraft`() {
        assertTrue(VanillaOverrides.PATH_BY_KEY.values.all { it.startsWith("gui/") && ".." !in it && '\\' !in it && ':' !in it }, VanillaOverrides.PATH_BY_KEY.toString())
        assertTrue(VanillaOverrides.PATH_BY_KEY.all { (key, path) -> key.endsWith(".png") && path.endsWith(key.removeSuffix(".png")) })
    }

    // --- Failures --------------------------------------------------------------------------------------------------

    @Test
    fun `a pack that cannot be read is skipped and reported once, the next one answers`() {
        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) { warnings += record.message }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val log = Logger.getLogger("gui-test")
        log.addHandler(handler)
        try {
            val damaged = FakePack("Damaged", mapOf(chestFile to standalonePng)).apply { failure = IOException("zip is broken") }
            val plugin = FakePack("CraftEngine", mapOf(chestFile to pluginPng))
            val sources = overrides(damaged, plugin)

            repeat(3) { assertContentEquals(pluginPng, sources.png(chest)) }

            assertEquals(1, warnings.count { "Damaged" in it }, warnings.toString())
            assertEquals(damaged.opened.get(), damaged.closed.get(), "a failing source is closed too")

            damaged.failure = null
            assertContentEquals(standalonePng, sources.png(chest))
            damaged.failure = IOException("again")
            sources.png(chest)
            assertEquals(2, warnings.count { "Damaged" in it }, "reported again after it read again")
        } finally {
            log.removeHandler(handler)
        }
    }
}
