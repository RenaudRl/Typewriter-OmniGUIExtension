package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.resourcepack.PackPathGuard
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipFile

/**
 * The files of a resource pack, addressed as the pack does (`assets/<namespace>/textures/item/ruby.png`).
 *
 * [read] returns null when the file is not there, is larger than `maxBytes`, or the path is not one the source can
 * safely hold; it throws [IOException] when the source exists but could not be read (a transient failure, which the
 * caller must not remember as an absence). It blocks on the disk: never call it from a game or Ktor thread.
 */
internal fun interface PackFiles : AutoCloseable {
    fun read(relative: String, maxBytes: Int): ByteArray?

    /** Releases what the source keeps open between reads (a zip). A source serves one request, then is closed. */
    override fun close() {}

    companion object {
        /** The first source that holds the file, in order. */
        fun first(sources: List<PackFiles>): PackFiles = object : PackFiles {
            override fun read(relative: String, maxBytes: Int): ByteArray? =
                sources.firstNotNullOfOrNull { it.read(relative, maxBytes) }

            override fun close() {
                val failures = sources.mapNotNull { runCatching { it.close() }.exceptionOrNull() }
                val first = failures.firstOrNull() ?: return
                failures.drop(1).forEach(first::addSuppressed)
                throw first
            }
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
 * A zip that does not exist, is a link, or whose real path leaves the real [confinedTo] (the plugin's data folder) is an
 * absent source; one that cannot be read throws [IOException].
 *
 * The archive is opened by the first read and kept until [close], so a request that reads many entries parses the central
 * directory once. Not thread-safe: one instance per request, which is how the readers hand it out.
 */
internal class ZipPackFiles(private val zip: Path, private val confinedTo: Path) : PackFiles {
    private var archive: ZipFile? = null

    override fun read(relative: String, maxBytes: Int): ByteArray? {
        val open = archive ?: openOrNull()?.also { archive = it } ?: return null
        val entry = open.getEntry(relative)?.takeIf { !it.isDirectory } ?: return null
        return open.getInputStream(entry).use { it.readUpTo(maxBytes) }
    }

    private fun openOrNull(): ZipFile? {
        if (!Files.isRegularFile(zip, LinkOption.NOFOLLOW_LINKS) || !PackPathGuard.staysUnder(confinedTo, zip)) return null
        return ZipFile(zip.toFile())
    }

    override fun close() {
        archive?.close()
        archive = null
    }
}

/**
 * The content folders of ItemsAdder, `contents/<namespace>/`, seen as a pack: `assets/<namespace>/<rest>` is
 * `contents/<namespace>/<rest>` or, for a raw resource pack, `contents/<namespace>/resourcepack/<namespace>/<rest>`.
 * Everything stays confined to [confinedTo] (the plugin's data folder, which holds [contents]): a linked namespace
 * folder is refused, and so is a linked [contents] itself.
 */
internal class ItemsAdderContentFiles(private val contents: Path, private val confinedTo: Path = contents) : PackFiles {
    override fun read(relative: String, maxBytes: Int): ByteArray? {
        val match = ASSET.matchEntire(relative) ?: return null
        val namespace = match.groupValues[1]
        val rest = match.groupValues[2]
        val folder = PackPathGuard.resolveUnder(contents, namespace)?.takeUnless(::isLink) ?: return null
        val raw = folder.resolve("resourcepack").resolve(namespace)
        return DirectoryPackFiles(folder, confinedTo).read(rest, maxBytes)
            ?: raw.takeUnless(::isLink)?.let { DirectoryPackFiles(it, confinedTo).read(rest, maxBytes) }
    }

    private companion object {
        val ASSET = Regex("^assets/([a-z0-9_.-]+)/(.+)$")

        /** A symbolic link or a junction (a reparse point reads as "other"): staying inside the data folder does not make it acceptable. */
        fun isLink(folder: Path): Boolean = runCatching {
            Files.readAttributes(folder, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).let { it.isSymbolicLink || it.isOther }
        }.getOrDefault(false)
    }
}
