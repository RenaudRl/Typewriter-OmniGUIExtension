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

    /**
     * The PNG rewritten with [KEPT_CHUNKS] only, or null when it is malformed. Walks every chunk without decoding any:
     * each length fits in what is left, each CRC matches (dropped chunks included), each type is four letters, every
     * critical chunk is a known one, each kept chunk has the length the PNG specification gives it ([lengthAllowed]),
     * `IHDR` comes first, at least one `IDAT`, and `IEND` comes last with nothing after it. Every other ancillary chunk
     * (text, colour profile, Exif, animation) is dropped, not refused: common editors write them. A payload glued after
     * `IEND` is refused and one in a dropped chunk is not written; `IDAT` is not decompressed, so what its compressed
     * stream holds is not judged here (the 1024 x 1024 bound and the 5 MiB upload limit still apply).
     */
    fun sanitized(bytes: ByteArray): ByteArray? {
        if (!hasSignature(bytes)) return null
        val out = java.io.ByteArrayOutputStream(bytes.size).apply { write(bytes, 0, SIGNATURE.size) }
        var at = SIGNATURE.size
        var index = 0
        var sawData = false
        while (at + CHUNK_OVERHEAD <= bytes.size) {
            val length = int(bytes, at)
            // A negative length is one above 2^31 - 1; the Long sum cannot overflow.
            if (length < 0 || at.toLong() + CHUNK_OVERHEAD + length > bytes.size) return null
            val type = String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            if (!type.all { it in 'A'..'Z' || it in 'a'..'z' } || (index == 0) != (type == "IHDR")) return null
            // Bit 5 of the first letter: uppercase is critical, and a decoder cannot skip an unknown critical chunk.
            if (type[0].isUpperCase() && type !in CRITICAL_CHUNKS) return null
            val crc = java.util.zip.CRC32().apply { update(bytes, at + 4, 4 + length) }.value
            if (crc != int(bytes, at + 8 + length).toLong() and 0xFFFFFFFFL) return null
            if (type in KEPT_CHUNKS) {
                if (!lengthAllowed(type, length)) return null
                out.write(bytes, at, CHUNK_OVERHEAD + length)
            }
            at += CHUNK_OVERHEAD + length
            index++
            if (type == "IDAT") sawData = true
            if (type == "IEND") return if (length == 0 && sawData && at == bytes.size) out.toByteArray() else null
        }
        return null // ended without IEND
    }

    /**
     * The data length the PNG specification gives a kept chunk: a `tIME` of 4 MiB with a valid CRC is not a time.
     * `IHDR` is checked by [dimensions], `IEND` by the walk, `IDAT` is free.
     */
    private fun lengthAllowed(type: String, length: Int): Boolean = when (type) {
        "gAMA" -> length == 4
        "cHRM" -> length == 32
        "sRGB" -> length == 1
        "pHYs" -> length == 9
        "tIME" -> length == 7
        "sBIT" -> length in 1..4
        "bKGD" -> length in 1..6
        "tRNS" -> length in 1..256
        "PLTE" -> length in 3..768 && length % 3 == 0
        else -> true
    }

    /** Length, type and CRC around the data of a chunk. */
    private const val CHUNK_OVERHEAD = 12

    private val CRITICAL_CHUNKS = setOf("IHDR", "PLTE", "IDAT", "IEND")

    /** What a written image keeps: the critical chunks and the ancillary ones that only tune the rendering. */
    private val KEPT_CHUNKS = CRITICAL_CHUNKS + setOf("tRNS", "gAMA", "cHRM", "sRGB", "sBIT", "pHYs", "bKGD", "tIME")

    private fun int(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
}
