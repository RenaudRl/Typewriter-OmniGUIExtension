package btcrenaud.gui.editor.pack

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class PackFingerprintTest {

    private val dir: Path = createTempDirectory("omnigui-fingerprint-test")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun files(vararg entries: Pair<String, String>) = entries.associate { (path, text) -> path to text.toByteArray() }

    @Test
    fun `the same files give the same stamp, whatever the order they are given in`() {
        val first = PackFingerprint.of(files("a" to "1", "b" to "2"))
        val second = PackFingerprint.of(linkedMapOf("b" to "2".toByteArray(), "a" to "1".toByteArray()))
        assertEquals(first, second)
        assertEquals(64, first.length, "SHA-256 in hexadecimal")
    }

    @Test
    fun `a changed byte, a renamed file or a moved boundary changes the stamp`() {
        val base = PackFingerprint.of(files("a" to "1", "b" to "2"))
        assertNotEquals(base, PackFingerprint.of(files("a" to "1", "b" to "3")))
        assertNotEquals(base, PackFingerprint.of(files("a" to "1", "c" to "2")))
        // "ab" + "" is not "a" + "b": each file is framed by its path and its length.
        assertNotEquals(PackFingerprint.of(files("a" to "b", "c" to "")), PackFingerprint.of(files("a" to "", "c" to "b")))
    }

    @Test
    fun `the stamp does not hash itself`() {
        val without = PackFingerprint.of(files("a" to "1"))
        val with = PackFingerprint.of(files("a" to "1", PackFingerprint.PATH to without))
        assertEquals(without, with)
    }

    private fun zip(name: String, vararg entries: Pair<String, String>): Path {
        val file = dir.resolve(name)
        ZipOutputStream(Files.newOutputStream(file)).use { zip ->
            for ((path, text) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `the stamp is read back from the pack a plugin built`() {
        val stamp = "ab".repeat(32)
        assertEquals(stamp, PackFingerprint.readFrom(zip("p.zip", PackFingerprint.PATH to "$stamp\n", "x" to "y")))
    }

    @Test
    fun `a missing file, a foreign zip and a file that is not a zip carry no stamp`() {
        assertNull(PackFingerprint.readFrom(dir.resolve("missing.zip")))
        assertNull(PackFingerprint.readFrom(zip("foreign.zip", "x" to "y")))
        val notZip = dir.resolve("not.zip").also { Files.writeString(it, "plain text") }
        assertNull(PackFingerprint.readFrom(notZip))
    }

    @Test
    fun `a blank stamp is no stamp`() {
        assertNull(PackFingerprint.of("  \n".toByteArray()))
        assertNull(PackFingerprint.of(null as ByteArray?))
    }
}
