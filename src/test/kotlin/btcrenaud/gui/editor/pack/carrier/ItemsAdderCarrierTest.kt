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

/**
 * ItemsAdder 4.x has no way to add to the pack it builds: the content is dropped as files in its contents folder.
 * On 5.x (an event that carries `setEntry`) the zip goes in through the event and the dropped files are taken out.
 */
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

    /** ItemsAdder 4.x: the probe finds no `setEntry`. */
    private fun carrier(warn: (String) -> Unit = {}) = ItemsAdderCarrier({ data }, warn, { null })

    /** ItemsAdder 5.x: the probe finds the entry methods (of [FakePackCompressedEvent]). */
    private fun carrier5x() = ItemsAdderCarrier(
        { data }, {},
        { ItemsAdderEntryApi.probe(javaClass.classLoader, FakePackCompressedEvent::class.java.name) },
    )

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

    // ─── Ownership: only what OmniGUI wrote is ever replaced or deleted ───────

    private val warnings = mutableListOf<String>()

    private fun sync(vararg entries: Pair<String, String>) =
        ItemsAdderCarrier.sync(root, content(*entries).files) { warnings += it }

    @Test
    fun `the manifest lists what was written and no more`() {
        sync("assets/gui/font/a.json" to "a", "pack.mcmeta" to "{}")

        val listed = Files.readAllLines(root.resolve(ItemsAdderCarrier.MANIFEST)).toSet()
        assertEquals(setOf("assets/gui/font/a.json", PackFingerprint.PATH), listed)
        assertFalse(Files.exists(root.resolve("${ItemsAdderCarrier.MANIFEST}.tmp")), "the temporary file is moved away")
    }

    @Test
    fun `a file of someone else that the content wants to write is kept and warned about`() {
        sync("assets/gui/font/a.json" to "ours")
        val theirs = root.resolve("assets/other/pack.json").also {
            Files.createDirectories(it.parent)
            Files.writeString(it, "theirs")
        }
        // The same path appears in the content later, with a file there that the manifest does not list.
        val collision = root.resolve("assets/gui/font/b.json").also { Files.writeString(it, "theirs too") }

        sync("assets/gui/font/a.json" to "ours", "assets/gui/font/b.json" to "ours")

        assertEquals("theirs too", Files.readString(collision), "never overwritten")
        assertEquals("theirs", Files.readString(theirs))
        assertTrue(warnings.any { "b.json" in it }, warnings.toString())
        assertFalse("assets/gui/font/b.json" in Files.readAllLines(root.resolve(ItemsAdderCarrier.MANIFEST)), "not claimed either")
    }

    @Test
    fun `a file of someone else that the content never mentions is never deleted`() {
        sync("assets/gui/font/a.json" to "ours")
        val theirs = root.resolve("assets/gui/font/theirs.json").also { Files.writeString(it, "theirs") }

        sync("assets/gui/font/other.json" to "ours")

        assertEquals("theirs", Files.readString(theirs))
        assertFalse(Files.exists(root.resolve("assets/gui/font/a.json")), "the file OmniGUI wrote and no longer has is deleted")
    }

    @Test
    fun `a file OmniGUI wrote and the content no longer has is deleted and leaves the manifest`() {
        sync("assets/gui/font/a.json" to "a", "assets/gui/font/b.json" to "b")

        assertTrue(sync("assets/gui/font/a.json" to "a"))

        assertFalse(Files.exists(root.resolve("assets/gui/font/b.json")))
        assertTrue(Files.isRegularFile(root.resolve("assets/gui/font/a.json")))
        assertFalse("assets/gui/font/b.json" in Files.readAllLines(root.resolve(ItemsAdderCarrier.MANIFEST)))
    }

    @Test
    fun `a folder with files and no manifest is refused, not adopted`() {
        val theirs = root.resolve("assets/mine/x.png").also {
            Files.createDirectories(it.parent)
            Files.writeString(it, "theirs")
        }

        assertFalse(sync("assets/gui/font/a.json" to "ours"))

        assertEquals("theirs", Files.readString(theirs))
        assertFalse(Files.exists(root.resolve("assets/gui/font/a.json")))
        assertFalse(Files.exists(root.resolve(ItemsAdderCarrier.MANIFEST)))
        assertTrue(warnings.any { ItemsAdderCarrier.MANIFEST in it }, warnings.toString())
    }

    @Test
    fun `an empty folder is written`() {
        Files.createDirectories(root)

        assertTrue(sync("assets/gui/font/a.json" to "ours"))
    }

    @Test
    fun `a file that is a symbolic link is neither overwritten nor followed`() {
        sync("assets/gui/font/a.json" to "ours")
        val outside = data.resolve("outside.txt").also { Files.writeString(it, "outside") }
        val link = root.resolve("assets/gui/font/a.json")
        Files.delete(link)
        if (!tryLink(link, outside)) return // creating a link needs a privilege on Windows: nothing to prove here

        sync("assets/gui/font/a.json" to "changed")

        assertEquals("outside", Files.readString(outside), "the target of the link is untouched")
        assertTrue(Files.isSymbolicLink(link))
        assertTrue(warnings.any { "symbolic link" in it }, warnings.toString())
    }

    @Test
    fun `a folder that is a symbolic link out of the root is not written through, nor emptied`() {
        sync("assets/gui/font/a.json" to "ours")
        val outside = data.resolve("outside-dir").also { Files.createDirectories(it) }
        Files.writeString(outside.resolve("keep.json"), "keep")
        val folder = root.resolve("assets/gui/font")
        folder.toFile().deleteRecursively()
        if (!tryLink(folder, outside)) return // see above

        sync("assets/gui/font/b.json" to "new")

        assertEquals(listOf("keep.json"), Files.list(outside).use { stream -> stream.map { it.fileName.toString() }.toList() })
        assertTrue(warnings.any { "b.json" in it }, warnings.toString())
    }

    @Test
    fun `a root that is a symbolic link is refused`() {
        val real = data.resolve("real-root").also { Files.createDirectories(it) }
        Files.createDirectories(root.parent)
        if (!tryLink(root, real, junctionOk = false)) return // see above

        assertFalse(sync("assets/gui/font/a.json" to "ours"))

        assertEquals(0, Files.list(real).use { it.count() })
    }

    // ─── Release: another pack ships the GUI now ─────────────────────────────

    @Test
    fun `release takes out the files OmniGUI wrote, the manifest and the folders left empty, and keeps the others`() {
        sync("assets/gui/font/a.json" to "a", "assets/gui/lang/en.json" to "b")
        val theirs = root.resolve("assets/gui/font/theirs.json").also { Files.writeString(it, "theirs") }
        val stamp = root.resolve(PackFingerprint.PATH)
        assertTrue(Files.isRegularFile(stamp))

        assertTrue(ItemsAdderCarrier.release(root) { warnings += it })

        assertFalse(Files.exists(root.resolve("assets/gui/font/a.json")))
        assertFalse(Files.exists(root.resolve("assets/gui/lang")), "the folder it left empty goes too")
        assertFalse(Files.exists(stamp))
        assertFalse(Files.exists(root.resolve(ItemsAdderCarrier.MANIFEST)))
        assertEquals("theirs", Files.readString(theirs), "a file that is not in the manifest stays")
    }

    @Test
    fun `release with no manifest touches nothing`() {
        val theirs = root.resolve("assets/mine/x.png").also {
            Files.createDirectories(it.parent)
            Files.writeString(it, "theirs")
        }

        assertFalse(ItemsAdderCarrier.release(root) { warnings += it })

        assertEquals("theirs", Files.readString(theirs))
    }

    @Test
    fun `a folder that was released can carry the pack again`() {
        sync("assets/gui/font/a.json" to "a")
        ItemsAdderCarrier.release(root) { warnings += it }

        assertTrue(sync("assets/gui/font/a.json" to "a"), warnings.toString())
    }

    @Test
    fun `release does not delete through a folder that is a link`() {
        sync("assets/gui/font/a.json" to "ours")
        val outside = data.resolve("outside-dir").also { Files.createDirectories(it) }
        Files.writeString(outside.resolve("a.json"), "keep")
        val folder = root.resolve("assets/gui/font")
        folder.toFile().deleteRecursively()
        if (!tryLink(folder, outside)) return // see above

        ItemsAdderCarrier.release(root) { warnings += it }

        assertEquals("keep", Files.readString(outside.resolve("a.json")))
        assertTrue(warnings.any { "symbolic link" in it }, warnings.toString())
    }

    // ─── A path the guard refuses is said, once ──────────────────────────────

    @Test
    fun `an asset path with a colon is warned about, not silently dropped`() {
        sync("assets/gui/font/a:b.json" to "x", "assets/gui/font/ok.json" to "ok")

        assertTrue(warnings.any { "a:b.json" in it }, warnings.toString())
        assertTrue(Files.isRegularFile(root.resolve("assets/gui/font/ok.json")))
    }

    @Test
    fun `the carrier says a refused path once, however many builds publish it`() {
        val said = mutableListOf<String>()
        val carrier = carrier { said += it }
        val content = content("assets/gui/font/a:b.json" to "x")

        carrier.publish(content)
        carrier.publish(content)

        assertEquals(1, said.count { "a:b.json" in it }, said.toString())
    }

    /** A symbolic link, or on Windows without the privilege a junction (directories only: it is not a symbolic link, the guard must still see it). */
    private fun tryLink(link: Path, target: Path, junctionOk: Boolean = true): Boolean = try {
        Files.createSymbolicLink(link, target)
        true
    } catch (_: Exception) {
        junctionOk && Files.isDirectory(target) && System.getProperty("os.name").startsWith("Windows") && runCatching {
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start().let {
                it.inputStream.readAllBytes()
                it.waitFor() == 0
            }
        }.getOrDefault(false)
    }

    @Test
    fun `without the ItemsAdder folder nothing is written and nothing is read`() {
        val missing = ItemsAdderCarrier({ null }, {}, { null })
        missing.publish(content("assets/a.json" to "{}"))
        assertNull(missing.builtFingerprint())
        assertContentEquals(emptyList<Path>(), Files.list(data).use { it.toList() })
    }

    // ─── ItemsAdder 5.x: the pack event takes the zip ───────────────────

    @Test
    fun `on 5x nothing is dropped in the folder of ItemsAdder`() {
        carrier5x().publish(content("assets/gui/font/a.json" to "a"))

        assertFalse(Files.exists(root), "the zip goes in through the event")
    }

    @Test
    fun `on 5x the files an earlier load dropped are taken out, the others stay`() {
        sync("assets/gui/font/a.json" to "a")
        val theirs = root.resolve("assets/gui/font/theirs.json").also { Files.writeString(it, "theirs") }

        carrier5x().publish(content("assets/gui/font/a.json" to "a"))

        assertFalse(Files.exists(root.resolve("assets/gui/font/a.json")))
        assertFalse(Files.exists(root.resolve(ItemsAdderCarrier.MANIFEST)))
        assertEquals("theirs", Files.readString(theirs))
    }

    @Test
    fun `on 5x the receipt is what was injected, not what an output zip says`() {
        val output = data.resolve("output/generated.zip").also { Files.createDirectories(it.parent) }
        ZipOutputStream(Files.newOutputStream(output)).use { zip ->
            zip.putNextEntry(ZipEntry(PackFingerprint.PATH))
            zip.write("cd".repeat(32).toByteArray())
            zip.closeEntry()
        }

        assertNull(carrier5x().builtFingerprint(), "nothing was injected by this carrier yet")
        assertEquals("cd".repeat(32), carrier().builtFingerprint(), "4.x reads the pack it built")
    }
}
