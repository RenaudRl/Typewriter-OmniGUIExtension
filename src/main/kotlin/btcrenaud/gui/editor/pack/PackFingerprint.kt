package btcrenaud.gui.editor.pack

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * The SHA-256 stamp that tells a pack plugin's pack "holds the current GUI content" apart from "holds an
 * older one, or none": it is a file of the GUI content itself, so it travels wherever the content goes.
 *
 * It is the receipt of [PackRebuildCycle]: after a plugin builds its pack, the stamp is read back from
 * the pack it produced.
 */
object PackFingerprint {

    /** Where the stamp sits in a pack. Part of the first release: never moved. */
    const val PATH = "assets/gui/omnigui.fingerprint"

    /** Hash of every file but the stamp itself, in path order, each framed by its path and length. */
    fun of(files: Map<String, ByteArray>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (path in files.keys.filter { it != PATH }.sorted()) {
            val name = path.toByteArray(StandardCharsets.UTF_8)
            val bytes = files.getValue(path)
            digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(name.size).array())
            digest.update(name)
            digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(bytes.size.toLong()).array())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The stamp read from [content] (`null`: this content carries none). */
    fun of(content: ByteArray?): String? = content?.toString(StandardCharsets.UTF_8)?.trim()?.takeIf { it.isNotEmpty() }

    /** The stamp inside the zip at [zip]; `null` when the file is missing, is not a zip, or holds no stamp. */
    fun readFrom(zip: Path): String? {
        if (!Files.isRegularFile(zip)) return null
        return try {
            ZipFile(zip.toFile()).use { archive ->
                val entry = archive.getEntry(PATH) ?: return null
                of(archive.getInputStream(entry).use { it.readNBytes(STAMP_MAX_BYTES) })
            }
        } catch (_: java.io.IOException) {
            // A pack being rewritten by its plugin is not a fault: the next build reports again.
            null
        }
    }

    /** A stamp is 64 hexadecimal digits; anything longer is not ours. */
    private const val STAMP_MAX_BYTES = 128
}
