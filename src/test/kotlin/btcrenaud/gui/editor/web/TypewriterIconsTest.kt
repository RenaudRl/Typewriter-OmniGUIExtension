package btcrenaud.gui.editor.web

import btcrenaud.gui.EngineLoggerStub
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A class loader that holds the given resources and counts how often it was asked for one. */
internal class CountingLoader(private val resources: Map<String, ByteArray> = emptyMap()) : ClassLoader(null) {
    private val asked = AtomicInteger()

    /** Resources requested so far, the probe included. */
    val calls: Int get() = asked.get()

    /** When set, every stream it hands out fails on the first read. */
    @Volatile
    var failingStreams = false

    override fun getResourceAsStream(name: String): InputStream? {
        asked.incrementAndGet()
        val bytes = resources[name] ?: return null
        return if (failingStreams) {
            object : InputStream() {
                override fun read(): Int = throw IOException("jar closed")
            }
        } else {
            ByteArrayInputStream(bytes)
        }
    }

    companion object {
        fun icon(id: String) = "${TypewriterIcons.ROOT}/$id.png"

        fun png(): ByteArray = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", it)
        }.toByteArray()

        /** A loader that holds a valid `stone` icon (so the probe passes) and the given further ones. */
        fun withStone(vararg more: Pair<String, ByteArray>) =
            CountingLoader(mapOf(icon("stone") to png()) + more.associate { icon(it.first) to it.second })
    }
}

class TypewriterIconsTest {

    init {
        EngineLoggerStub.install()
    }

    private fun id(raw: String) = assertNotNull(MaterialIconId.parse(raw), raw)

    // --- Identifiant ---------------------------------------------------------------------------------------------

    @Test
    fun `id - lowercase letters, digits and underscore, 1 to 64 characters`() {
        listOf("stone", "oak_planks", "a", "x1_2", "a".repeat(64)).forEach { assertEquals(it, MaterialIconId.parse(it)?.value) }
    }

    @Test
    fun `id - everything else is refused`() {
        listOf(
            "", "Stone", "STONE", "a".repeat(65), "../x", "..", "a/b", "a\\b", "a.b", "a b", "a-b", "stone\n", "stone\u0000",
            "%2e%2e", "stone.png", "é", "pierré",
        ).forEach { assertNull(MaterialIconId.parse(it), it) }
        assertNull(MaterialIconId.parse(null))
    }

    // --- Lecture, signature, taille -----------------------------------------------------------------------------

    @Test
    fun `read - an icon of the jar is returned byte for byte`() {
        val oak = CountingLoader.png()
        val icons = TypewriterIcons(CountingLoader.withStone("oak_planks" to oak))

        assertContentEquals(oak, icons.png(id("oak_planks")))
        assertNull(icons.png(id("missing")))
    }

    @Test
    fun `read - bytes without a PNG signature are refused`() {
        val icons = TypewriterIcons(CountingLoader.withStone("fake" to "<html>not a png</html>".toByteArray(), "short" to byteArrayOf(0x89.toByte(), 0x50)))

        assertTrue(icons.available, "the probe is a real PNG")
        assertNull(icons.png(id("fake")))
        assertNull(icons.png(id("short")))
    }

    @Test
    fun `read - an icon over 64 KiB is refused, one of exactly 64 KiB is served`() {
        val signature = CountingLoader.png().copyOf(8)
        val exact = signature + ByteArray(TypewriterIcons.MAX_ICON_BYTES - signature.size)
        val over = exact + 0
        val icons = TypewriterIcons(CountingLoader.withStone("exact" to exact, "over" to over))

        assertEquals(TypewriterIcons.MAX_ICON_BYTES, icons.png(id("exact"))?.size)
        assertNull(icons.png(id("over")))
    }

    @Test
    fun `read - a stream that fails is an absent icon, not an exception`() {
        val loader = CountingLoader.withStone("oak_planks" to CountingLoader.png())
        val icons = TypewriterIcons(loader)
        loader.failingStreams = true

        assertNull(icons.png(id("oak_planks")))
    }

    @Test
    fun `read - a failed read answers absent for that request only and caches nothing, the icon is served once reading works`() {
        val oak = CountingLoader.png()
        val loader = CountingLoader.withStone("oak_planks" to oak)
        val icons = TypewriterIcons(loader)
        val cachedAfterProbe = icons.cachedCount

        loader.failingStreams = true
        assertNull(icons.png(id("oak_planks")))
        assertEquals(cachedAfterProbe, icons.cachedCount, "a read failure is not remembered as an absence")

        loader.failingStreams = false
        assertContentEquals(oak, icons.png(id("oak_planks")))
        assertEquals(cachedAfterProbe + 1, icons.cachedCount)
    }

    @Test
    fun `read - a failing jar is reported once, and again only after a read worked in between`() {
        val loader = CountingLoader.withStone("oak_planks" to CountingLoader.png(), "birch_planks" to CountingLoader.png())
        val warnings = mutableListOf<String>()
        val icons = TypewriterIcons(loader, warn = { warnings += it })

        loader.failingStreams = true
        repeat(5) { assertNull(icons.png(id("oak_planks"))) }
        assertNull(icons.png(id("birch_planks")))
        assertEquals(1, warnings.size, "one warning, then silence: $warnings")

        loader.failingStreams = false
        assertNotNull(icons.png(id("oak_planks")))
        loader.failingStreams = true
        assertNull(icons.png(id("birch_planks")))
        assertEquals(2, warnings.size, "a new failure after a success is news")
    }

    // --- Sonde ---------------------------------------------------------------------------------------------------

    @Test
    fun `probe - a stone icon makes the icons available`() {
        val loader = CountingLoader.withStone()
        val icons = TypewriterIcons(loader)

        assertTrue(icons.available)
        assertEquals(1, loader.calls, "the probe asks once")
    }

    @Test
    fun `probe - without stone nothing is served, whatever the other icons`() {
        val loader = CountingLoader(mapOf(CountingLoader.icon("oak_planks") to CountingLoader.png()))
        val icons = TypewriterIcons(loader)
        val callsAfterProbe = loader.calls

        assertFalse(icons.available)
        assertNull(icons.png(id("oak_planks")))
        assertNull(icons.png(id("stone")))
        assertEquals(callsAfterProbe, loader.calls, "an unavailable source is not asked again")
    }

    @Test
    fun `probe - a stone that is not a PNG, or no class loader at all, is unavailable`() {
        assertFalse(TypewriterIcons(CountingLoader(mapOf(CountingLoader.icon("stone") to ByteArray(10)))).available)
        assertFalse(TypewriterIcons(null).available)
        assertFalse(TypewriterIcons.absent().available)
    }

    // --- Cache ---------------------------------------------------------------------------------------------------

    @Test
    fun `cache - a found icon and a missing one are each loaded once`() {
        val loader = CountingLoader.withStone("oak_planks" to CountingLoader.png())
        val icons = TypewriterIcons(loader)
        val callsAfterProbe = loader.calls

        repeat(3) {
            assertNotNull(icons.png(id("oak_planks")))
            assertNull(icons.png(id("missing")))
        }

        assertEquals(callsAfterProbe + 2, loader.calls)
    }

    @Test
    fun `cache - holds at most its capacity, negative answers included, and drops the least recently used`() {
        val loader = CountingLoader.withStone()
        val icons = TypewriterIcons(loader, capacity = 3)

        // stone (the probe) + two unknown ids fill it; stone is read again, so "a" is the oldest
        icons.png(id("a"))
        icons.png(id("b"))
        icons.png(id("stone"))
        icons.png(id("c"))

        assertEquals(3, icons.cachedCount)
        val before = loader.calls
        icons.png(id("stone"))
        icons.png(id("c"))
        assertEquals(before, loader.calls, "the recent ones are still cached")
        icons.png(id("a"))
        assertEquals(before + 1, loader.calls, "the oldest one was dropped and is loaded again")
        assertEquals(3, icons.cachedCount)
    }

    @Test
    fun `cache - a flood of distinct ids never grows it past the default capacity`() {
        val icons = TypewriterIcons(CountingLoader.withStone())

        repeat(TypewriterIcons.CACHE_CAPACITY + 500) { icons.png(id("unknown_$it")) }

        assertEquals(TypewriterIcons.CACHE_CAPACITY, icons.cachedCount)
        assertEquals(4096, TypewriterIcons.CACHE_CAPACITY)
    }
}
