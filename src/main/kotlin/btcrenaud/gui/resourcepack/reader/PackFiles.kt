package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.resourcepack.PackPathGuard
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * The files of a resource pack, addressed as the pack does (`assets/<namespace>/textures/item/ruby.png`).
 *
 * [read] returns null when the file is not there, is larger than `maxBytes`, or the path is not one the source can
 * safely hold; it throws [IOException] when the source exists but could not be read (a transient failure, which the
 * caller must not remember as an absence). It blocks on the disk: never call it from a game or Ktor thread.
 */
internal fun interface PackFiles {
    fun read(relative: String, maxBytes: Int): ByteArray?

    companion object {
        /** The first source that holds the file, in order. */
        fun first(sources: List<PackFiles>): PackFiles = PackFiles { relative, maxBytes ->
            sources.firstNotNullOfOrNull { it.read(relative, maxBytes) }
        }
    }
}

/** At most [maxBytes] of this stream, or null when there is more. */
private fun InputStream.readUpTo(maxBytes: Int): ByteArray? = readNBytes(maxBytes + 1).takeIf { it.size <= maxBytes }

/**
 * A pack unpacked in the directory [root]. The path is resolved by [PackPathGuard] (no `..`, no absolute path), and a
 * file that is a symbolic link, or whose real path leaves the real [confinedTo], is refused: a link dropped in a pack
 * folder leads nowhere else. [confinedTo] is [root] unless the pack sits inside a larger tree that must hold it
 * (a plugin's data folder), so that a linked `root` is refused too.
 */
internal class DirectoryPackFiles(private val root: Path, private val confinedTo: Path = root) : PackFiles {
    override fun read(relative: String, maxBytes: Int): ByteArray? {
        val file = PackPathGuard.resolveUnder(root, relative) ?: return null
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !PackPathGuard.staysUnder(confinedTo, file)) return null
        if (Files.size(file) > maxBytes) return null
        return Files.newInputStream(file).use { it.readUpTo(maxBytes) }
    }
}

/**
 * A pack zip. One entry is read at a time and never extracted, so no entry name can reach the file system; the read is
 * bounded by [maxBytes] whatever size the entry declares (a zip bomb costs [maxBytes], not its inflated size).
 * A zip that does not exist is an absent source; one that cannot be read throws [IOException].
 */
internal class ZipPackFiles(private val zip: Path) : PackFiles {
    override fun read(relative: String, maxBytes: Int): ByteArray? {
        if (!Files.isRegularFile(zip)) return null
        return ZipFile(zip.toFile()).use { archive ->
            val entry = archive.getEntry(relative)?.takeIf { !it.isDirectory } ?: return@use null
            archive.getInputStream(entry).use { it.readUpTo(maxBytes) }
        }
    }
}

/**
 * The content folders of ItemsAdder, `contents/<namespace>/`, seen as a pack: `assets/<namespace>/<rest>` is
 * `contents/<namespace>/<rest>` or, for a raw resource pack, `contents/<namespace>/resourcepack/<namespace>/<rest>`.
 * Everything stays confined to [contents]: a linked namespace folder is refused.
 */
internal class ItemsAdderContentFiles(private val contents: Path) : PackFiles {
    override fun read(relative: String, maxBytes: Int): ByteArray? {
        val match = ASSET.matchEntire(relative) ?: return null
        val namespace = match.groupValues[1]
        val rest = match.groupValues[2]
        val folder = PackPathGuard.resolveUnder(contents, namespace) ?: return null
        return DirectoryPackFiles(folder, contents).read(rest, maxBytes)
            ?: DirectoryPackFiles(folder.resolve("resourcepack").resolve(namespace), contents).read(rest, maxBytes)
    }

    private companion object {
        val ASSET = Regex("^assets/([a-z0-9_.-]+)/(.+)$")
    }
}
