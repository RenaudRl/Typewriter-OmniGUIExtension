package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.pack.PackFingerprint
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An event with the methods ItemsAdder 5.x gave `ItemsAdderPackCompressedEvent` (javap, 5.0.0-beta-2). */
class FakePackCompressedEvent {
    val entries = LinkedHashMap<String, ByteArray>()

    fun getEntry(path: String): Any? = entries[path]

    fun setEntry(path: String, bytes: ByteArray) {
        entries[path] = bytes
    }
}

/** An event like the one of ItemsAdder 4.x: nothing to set entries with. */
class FakeLegacyPackEvent

/** ItemsAdder 5.x: the GUI zip goes into the entries of the pack being built, found by reflection. */
class ItemsAdderEntryApiTest {

    private val folder: Path = createTempDirectory("omnigui-ia-entries")

    @AfterTest
    fun cleanUp() {
        folder.toFile().deleteRecursively()
    }

    private val stamp = "ab".repeat(32)

    private fun guiZip(): Path = folder.resolve("gui.zip").also { zip ->
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            for ((path, text) in mapOf(
                "pack.mcmeta" to "{}",
                "assets/gui/" to "",
                "assets/gui/font/space.json" to "{\"providers\":[]}",
                PackFingerprint.PATH to stamp,
            )) {
                out.putNextEntry(ZipEntry(path))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
    }

    private class RecordingLoader(private val parent: ClassLoader) : ClassLoader(parent) {
        val asked = mutableListOf<String>()

        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            asked += name
            return parent.loadClass(name)
        }
    }

    private fun probe(eventClass: Class<*>) = ItemsAdderEntryApi.probe(javaClass.classLoader, eventClass.name)

    // ─── The probe ───────────────────────────────────────────────────────

    @Test
    fun `an event with getEntry and setEntry is found, through the loader that was given`() {
        val loader = RecordingLoader(javaClass.classLoader)

        val api = ItemsAdderEntryApi.probe(loader, FakePackCompressedEvent::class.java.name)

        assertNotNull(api)
        assertEquals(listOf(FakePackCompressedEvent::class.java.name), loader.asked)
    }

    @Test
    fun `an event without those methods is the 4x one, and so is no plugin at all`() {
        assertNull(probe(FakeLegacyPackEvent::class.java))
        assertNull(ItemsAdderEntryApi.probe(javaClass.classLoader, "dev.lone.itemsadder.NoSuchEvent"))
        assertNull(ItemsAdderEntryApi.probe(null, FakePackCompressedEvent::class.java.name), "plugin not enabled")
    }

    @Test
    fun `the event of the ItemsAdder API this is built against, 4x, has no entry methods`() {
        assertNull(ItemsAdderEntryApi.probe(javaClass.classLoader), "ItemsAdderPackCompressedEvent of API 4.0.17")
    }

    // ─── The injection ───────────────────────────────────────────────────

    @Test
    fun `the assets of the GUI zip become entries, the stamp with them, and pack mcmeta stays out`() {
        val event = FakePackCompressedEvent()

        val receipt = probe(FakePackCompressedEvent::class.java)!!.inject(event, guiZip()) { error(it) }

        assertEquals(stamp, receipt)
        assertEquals(setOf("assets/gui/font/space.json", PackFingerprint.PATH), event.entries.keys)
        assertContentEquals("{\"providers\":[]}".toByteArray(), event.entries.getValue("assets/gui/font/space.json"))
    }

    @Test
    fun `an entry the pack already holds is kept, said, and there is no receipt`() {
        val event = FakePackCompressedEvent().also { it.entries["assets/gui/font/space.json"] = "theirs".toByteArray() }
        val said = mutableListOf<String>()

        val receipt = probe(FakePackCompressedEvent::class.java)!!.inject(event, guiZip()) { said += it }

        assertNull(receipt, "the pack does not hold all of the content")
        assertContentEquals("theirs".toByteArray(), event.entries.getValue("assets/gui/font/space.json"))
        assertTrue(said.any { "space.json" in it }, said.toString())
        assertTrue(PackFingerprint.PATH in event.entries, "what was free is still injected")
    }

    @Test
    fun `a zip that cannot be read injects nothing and says so`() {
        val event = FakePackCompressedEvent()
        val said = mutableListOf<String>()

        val receipt = probe(FakePackCompressedEvent::class.java)!!.inject(event, folder.resolve("missing.zip")) { said += it }

        assertNull(receipt)
        assertTrue(event.entries.isEmpty())
        assertEquals(1, said.size, said.toString())
    }
}
