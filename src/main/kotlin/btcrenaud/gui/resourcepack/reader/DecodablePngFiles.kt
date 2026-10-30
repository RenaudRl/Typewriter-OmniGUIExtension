package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.editor.assets.PngHeader
import btcrenaud.gui.viewport.SafeImages

/**
 * A [PackFiles] that hands out a `.png` only when ImageIO decodes it: a header that looks right (what [PngHeader] checks)
 * does not make a file a picture, and a protected or obfuscated archive can hold entries that only look like PNGs.
 * Refusing one answers "absent" for that source, so [PackFiles.first] goes on to the next, and the browser never gets
 * a broken image. Other entries (JSON) pass through untouched. Closing it closes [source]. [maxSide] is the largest side
 * decoded, the size [SafeImages] reads from the header before it allocates any pixel.
 */
internal class DecodablePngFiles(private val source: PackFiles, private val maxSide: Int = PngHeader.MAX_SIDE) : PackFiles {
    override fun read(relative: String, maxBytes: Int): ByteArray? {
        val bytes = source.read(relative, maxBytes) ?: return null
        if (!relative.endsWith(".png", ignoreCase = true)) return bytes
        return bytes.takeIf { SafeImages.read(it, maxSide) != null }
    }

    override fun close() = source.close()
}
