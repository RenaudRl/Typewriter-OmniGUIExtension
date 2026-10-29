package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.pack.PackFingerprint
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ItemsAdder has no event for an external pack: the content is dropped as files in its contents folder. */
class ItemsAdderCarrierTest {

    private val data: Path = createTempDirectory("omnigui-ia-test")
    private val root: Path = data.resolve("contents/${ItemsAdderCarrier.CONTENT_FOLDER}/resourcepack")

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    @AfterTest
    fun cleanUp() {
        data.toFile().deleteRecursively()
    }

    private fun content(vararg entries: Pair<String, String>): GuiPackContent {
        val files = TreeMap<String, ByteArray>()
        entries.forEach { (path, text) -> files[path] = text.toByteArray() }
        files[PackFingerprint.PATH] = PackFingerprint.of(files).toByteArray()
        return GuiPackContent(files, emptyMap())
    }

    private fun carrier() = ItemsAdderCarrier { data }

    @Test
    fun `the assets land in the resource pack folder of the omnigui namespace, the stamp with them`() {
        val content = content(
            "pack.mcmeta" to "{}",
            "pack.png" to "png",
            "assets/gui/font/space.json" to "{\"providers\":[]}",
            "assets/minecraft/textures/gui/button.png" to "button",
        )

        carrier().publish(content)

        assertEquals("{\"providers\":[]}", Files.readString(root.resolve("assets/gui/font/space.json")))
        assertEquals("button", Files.readString(root.resolve("assets/minecraft/textures/gui/button.png")))
        assertTrue(Files.isRegularFile(root.resolve(PackFingerprint.PATH)), "the receipt travels with the content")
        assertFalse(Files.exists(root.resolve("pack.mcmeta")), "ItemsAdder owns pack.mcmeta")
        assertFalse(Files.exists(root.resolve("pack.png")), "ItemsAdder owns pack.png")
    }

    @Test
    fun `a file the content no longer has is removed, and only inside the owned folder`() {
        carrier().publish(content("assets/gui/font/old.json" to "old", "assets/gui/font/keep.json" to "keep"))
        val neighbour = data.resolve("contents/other/resourcepack/assets/x.png").also {
            Files.createDirectories(it.parent)
            Files.writeString(it, "not ours")
        }

        carrier().publish(content("assets/gui/font/keep.json" to "keep"))

        assertFalse(Files.exists(root.resolve("assets/gui/font/old.json")))
        assertTrue(Files.isRegularFile(root.resolve("assets/gui/font/keep.json")))
        assertEquals("not ours", Files.readString(neighbour))
    }

    @Test
    fun `identical content is not rewritten`() {
        val content = content("assets/gui/font/space.json" to "{}")
        carrier().publish(content)
        val file = root.resolve("assets/gui/font/space.json")
        val old = FileTime.fromMillis(1_000_000_000_000L).also { Files.setLastModifiedTime(file, it) }

        carrier().publish(content)

        assertEquals(old, Files.getLastModifiedTime(file))
        assertFalse(ItemsAdderCarrier.sync(root, content.files), "nothing changed")
    }

    @Test
    fun `a path that would leave the folder is not written`() {
        val escaped = ItemsAdderCarrier.sync(root, mapOf("assets/../../escape.txt" to "x".toByteArray()))

        assertFalse(escaped)
        assertFalse(Files.exists(root.resolve("escape.txt")))
        assertFalse(Files.exists(data.resolve("contents/${ItemsAdderCarrier.CONTENT_FOLDER}/escape.txt")))
    }

    @Test
    fun `the fingerprint is read from the pack ItemsAdder built`() {
        assertNull(carrier().builtFingerprint(), "no pack built yet")
        val stamp = "cd".repeat(32)
        val output = data.resolve("output/generated.zip").also { Files.createDirectories(it.parent) }
        ZipOutputStream(Files.newOutputStream(output)).use { zip ->
            zip.putNextEntry(ZipEntry(PackFingerprint.PATH))
            zip.write(stamp.toByteArray())
            zip.closeEntry()
        }

        assertEquals(stamp, carrier().builtFingerprint())
    }

    @Test
    fun `without the ItemsAdder folder nothing is written and nothing is read`() {
        val missing = ItemsAdderCarrier { null }
        missing.publish(content("assets/a.json" to "{}"))
        assertNull(missing.builtFingerprint())
        assertContentEquals(emptyList<Path>(), Files.list(data).use { it.toList() })
    }
}
