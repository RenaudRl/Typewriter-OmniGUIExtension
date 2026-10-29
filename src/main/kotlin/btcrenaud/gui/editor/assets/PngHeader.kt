package btcrenaud.gui.editor.assets

/**
 * The first [LENGTH] bytes of a PNG: the signature and the `IHDR` chunk that gives the size of the image.
 *
 * Read by hand so that an upload is judged BEFORE any decoder sees it: a PNG of 1 x 100 000 pixels is a few kilobytes
 * on the wire and a 400 KB (or, at 100 000 x 100 000, a 40 GB) raster once decoded. Nothing here allocates more than
 * the [Dimensions] it returns.
 */
internal object PngHeader {
    const val LENGTH = 24

    /** Both sides at most, in pixels: a GUI texture is far below it, and 1024 x 1024 decodes to 4 MiB. */
    const val MAX_SIDE = 1024

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val IHDR = byteArrayOf(0x49, 0x48, 0x44, 0x52)
    private const val IHDR_DATA_LENGTH = 13

    data class Dimensions(val width: Int, val height: Int) {
        val withinLimits: Boolean get() = width in 1..MAX_SIDE && height in 1..MAX_SIDE
    }

    fun hasSignature(bytes: ByteArray): Boolean =
        bytes.size >= SIGNATURE.size && (SIGNATURE.indices).all { bytes[it] == SIGNATURE[it] }

    /** The declared size, or null when [bytes] do not start with a signature followed by a well-formed `IHDR` chunk. */
    fun dimensions(bytes: ByteArray): Dimensions? {
        if (bytes.size < LENGTH || !hasSignature(bytes)) return null
        if (int(bytes, 8) != IHDR_DATA_LENGTH) return null
        if (!(0..3).all { bytes[12 + it] == IHDR[it] }) return null
        val width = int(bytes, 16)
        val height = int(bytes, 20)
        // The PNG specification allows 1..2^31-1; a negative value here is a value above it.
        return if (width > 0 && height > 0) Dimensions(width, height) else null
    }

    private fun int(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
}
