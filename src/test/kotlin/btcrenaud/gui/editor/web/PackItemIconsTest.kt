package btcrenaud.gui.editor.web

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.resourcepack.reader.PackFiles
import btcrenaud.gui.resourcepack.reader.PackItemHint
import btcrenaud.gui.resourcepack.reader.PackItemId
import btcrenaud.gui.resourcepack.reader.PackReader
import btcrenaud.gui.resourcepack.reader.PackTestFixtures
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A reader over in-memory files that counts what it is asked and can be made to fail. */
internal class FakeReader(
    override val pluginName: String = "Fake",
    private val known: Set<String> = setOf("default:cap"),
    private val pack: Map<String, ByteArray> = PackTestFixtures.capPack(PackTestFixtures.png()),
) : PackReader {
    val describeCalls = AtomicInteger()
    val filesCalls = AtomicInteger()

    @Volatile
    var describeFailure: Throwable? = null

    @Volatile
    var readFailure: IOException? = null

    /** Whether `describe` was called from inside [GlobalThread.run]. */
    @Volatile
    var describedOnGlobalThread = true

    override fun describe(id: PackItemId): PackItemHint? {
        describeCalls.incrementAndGet()
        describedOnGlobalThread = describedOnGlobalThread && RecordingGlobalThread.inside.get()
        describeFailure?.let { throw it }
        return if (id.value in known) PackItemHint() else null
    }

    val closeCalls = AtomicInteger()

    override fun files(): PackFiles {
        filesCalls.incrementAndGet()
        return object : PackFiles {
            override fun read(relative: String, maxBytes: Int): ByteArray? {
                readFailure?.let { throw it }
                return pack[relative]?.takeIf { it.size <= maxBytes }
            }

            override fun close() {
                closeCalls.incrementAndGet()
            }
        }
    }
}

/** Runs the block where it is called, and says so while it runs: how a test proves the plugin was asked through the global thread. */
internal object RecordingGlobalThread : GlobalThread {
    val inside = ThreadLocal.withInitial { false }
    val hops = AtomicInteger()

    override suspend fun <T> run(block: () -> T): T {
        hops.incrementAndGet()
        inside.set(true)
        try {
            return block()
        } finally {
            inside.set(false)
        }
    }
}

class PackItemIconsTest {

    init {
        EngineLoggerStub.install()
    }

    private fun id(raw: String) = assertNotNull(PackItemId.parse(raw), raw)

    private fun icons(vararg readers: PackReader, capacity: Int = PackItemIcons.CACHE_CAPACITY) =
        PackItemIcons(readers.toList(), RecordingGlobalThread, capacity)

    private fun PackItemIcons.pngOf(raw: String): ByteArray? = runBlocking { png(id(raw)) }

    @Test
    fun `no reader means unavailable and every id is absent`() {
        val none = PackItemIcons.absent()

        assertFalse(none.available)
        assertNull(none.pngOf("default:cap"))
        assertTrue(icons(FakeReader()).available)
    }

    @Test
    fun `the plugin is asked on the global thread, the files are read afterwards`() {
        val reader = FakeReader()
        val hops = RecordingGlobalThread.hops.get()

        assertNotNull(icons(reader).pngOf("default:cap"))

        assertTrue(reader.describedOnGlobalThread, "describe ran outside GlobalThread.run")
        assertEquals(hops + 1, RecordingGlobalThread.hops.get())
        assertEquals(1, reader.filesCalls.get())
    }

    @Test
    fun `the first reader that knows the item and finds its PNG answers, the others are not asked`() {
        val skipped = FakeReader("A", known = emptySet())
        val answers = FakeReader("B")
        val unused = FakeReader("C")

        assertNotNull(icons(skipped, answers, unused).pngOf("default:cap"))

        assertEquals(1, skipped.describeCalls.get())
        assertEquals(0, skipped.filesCalls.get(), "a reader that does not know the id reads no file")
        assertEquals(0, unused.describeCalls.get())
    }

    @Test
    fun `a found icon and a missing one are each looked up once`() {
        val reader = FakeReader(known = setOf("default:cap", "default:nopng"))
        val icons = icons(reader)

        repeat(3) {
            assertNotNull(icons.pngOf("default:cap"))
            assertNull(icons.pngOf("default:nopng"), "known by the plugin, no texture in the pack")
            assertNull(icons.pngOf("default:unknown"))
        }

        assertEquals(3, reader.describeCalls.get())
        assertEquals(3, icons.cachedCount)
    }

    @Test
    fun `a missing icon is asked again once its answer has expired, a found one stays`() {
        // Nexo loads its items asynchronously and fires no event: an icon asked before the end of that load was absent for good.
        var clock = 0L
        val reader = FakeReader(known = emptySet())
        val icons = PackItemIcons(listOf(reader), RecordingGlobalThread, now = { clock })

        assertNull(icons.pngOf("default:cap"))
        clock += PackItemIcons.MISSING_TTL_NANOS - 1
        assertNull(icons.pngOf("default:cap"))
        assertEquals(1, reader.describeCalls.get(), "still remembered within its lifetime")

        val loaded = FakeReader()
        val later = PackItemIcons(listOf(loaded), RecordingGlobalThread, now = { clock })
        assertNotNull(later.pngOf("default:cap"))
        clock += PackItemIcons.MISSING_TTL_NANOS * 10
        assertNotNull(later.pngOf("default:cap"))
        assertEquals(1, loaded.describeCalls.get(), "a found icon does not expire")

        clock += 1
        assertNull(icons.pngOf("default:cap"))
        assertEquals(2, reader.describeCalls.get(), "the expired absence is asked again")
    }

    @Test
    fun `after a pack rebuild every answer is asked again, a missing icon included`() {
        val reader = FakeReader()
        val icons = icons(reader)
        assertNotNull(icons.pngOf("default:cap"))
        assertNull(icons.pngOf("default:new"))

        icons.forget()

        assertEquals(0, icons.cachedCount)
        assertNotNull(icons.pngOf("default:cap"))
        assertNull(icons.pngOf("default:new"))
        assertEquals(4, reader.describeCalls.get(), "each id asked again after the rebuild")
    }

    @Test
    fun `a read that fails is absent for that request only, nothing is remembered, and the icon is served once reading works`() {
        val reader = FakeReader()
        val icons = icons(reader)
        reader.readFailure = IOException("disk gone")

        assertNull(icons.pngOf("default:cap"))
        assertEquals(0, icons.cachedCount, "an IOException is not an absence")

        reader.readFailure = null
        assertNotNull(icons.pngOf("default:cap"))
        assertEquals(1, icons.cachedCount)
    }

    @Test
    fun `the files of a lookup are closed once it is over, whether it read or failed`() {
        val reader = FakeReader()
        val icons = icons(reader)
        reader.readFailure = IOException("disk gone")

        icons.pngOf("default:cap")
        reader.readFailure = null
        icons.pngOf("default:cap")

        assertEquals(2, reader.filesCalls.get())
        assertEquals(2, reader.closeCalls.get())
    }

    @Test
    fun `a source that keeps failing is reported once, and again only after it read again`() {
        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) { warnings += record.message }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val log = Logger.getLogger("gui-test")
        log.addHandler(handler)
        try {
            val reader = FakeReader("Damaged", known = setOf("default:cap", "default:other"))
            val icons = icons(reader)
            fun reported() = warnings.count { "Damaged" in it && "could not be read" in it }
            reader.readFailure = IOException("zip END header not found")

            repeat(5) { icons.pngOf("default:other") }
            assertEquals(1, reported(), warnings.toString())

            reader.readFailure = null
            assertNotNull(icons.pngOf("default:cap")) // it reads again
            reader.readFailure = IOException("zip END header not found")
            repeat(3) { icons.pngOf("default:other") }
            assertEquals(2, reported(), warnings.toString())
        } finally {
            log.removeHandler(handler)
        }
    }

    @Test
    fun `a plugin that throws is absent for that request only and nothing is remembered`() {
        val reader = FakeReader()
        val icons = icons(reader)
        reader.describeFailure = IllegalStateException("plugin is reloading")

        assertNull(icons.pngOf("default:cap"))
        assertNull(icons.pngOf("default:cap"))
        assertEquals(0, icons.cachedCount)
        assertEquals(2, reader.describeCalls.get(), "asked again, not served from a stale negative")

        reader.describeFailure = null
        assertNotNull(icons.pngOf("default:cap"))
    }

    @Test
    fun `a linkage error of the plugin is handled like any other failure`() {
        val reader = FakeReader().apply { describeFailure = NoClassDefFoundError("gone") }

        assertNull(icons(reader).pngOf("default:cap"))
    }

    @Test
    fun `the global thread that does not answer in time is a transient failure`() {
        val timingOut = object : GlobalThread {
            override suspend fun <T> run(block: () -> T): T = withTimeout(1) { kotlinx.coroutines.delay(10_000); block() }
        }
        val icons = PackItemIcons(listOf(FakeReader()), timingOut)

        assertNull(runBlocking { icons.png(id("default:cap")) })
        assertEquals(0, icons.cachedCount)
    }

    @Test
    fun `when one reader fails and another does not know the id the answer is not remembered`() {
        val failing = FakeReader("A").apply { describeFailure = IllegalStateException("down") }
        val other = FakeReader("B", known = emptySet())
        val icons = icons(failing, other)

        assertNull(icons.pngOf("default:cap"))
        assertEquals(0, icons.cachedCount, "A might know it")
    }

    @Test
    fun `the cache holds at most its capacity, negative answers included, and drops the least recently used`() {
        val reader = FakeReader()
        val icons = icons(reader, capacity = 3)

        icons.pngOf("default:a")
        icons.pngOf("default:b")
        icons.pngOf("default:cap")
        icons.pngOf("default:c")

        assertEquals(3, icons.cachedCount)
        val before = reader.describeCalls.get()
        icons.pngOf("default:cap")
        icons.pngOf("default:c")
        assertEquals(before, reader.describeCalls.get(), "the recent ones are still cached")
        icons.pngOf("default:a")
        assertEquals(before + 1, reader.describeCalls.get(), "the oldest one was dropped and is looked up again")
        assertEquals(3, icons.cachedCount)
    }

    @Test
    fun `a flood of distinct ids never grows the cache past the default capacity`() {
        val icons = icons(FakeReader())

        repeat(PackItemIcons.CACHE_CAPACITY + 200) { icons.pngOf("default:unknown_$it") }

        assertEquals(PackItemIcons.CACHE_CAPACITY, icons.cachedCount)
        assertEquals(1024, PackItemIcons.CACHE_CAPACITY)
    }

    @Test
    fun `the PNG is served byte for byte`() {
        val png = PackTestFixtures.png(0x778899)
        val icons = icons(FakeReader(pack = PackTestFixtures.capPack(png)))

        assertContentEquals(png, icons.pngOf("default:cap"))
    }
}
