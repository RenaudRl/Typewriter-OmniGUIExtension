package btcrenaud.gui.editor.assets

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An imported name becomes a valid texture id (lowercase), two different original names no longer overwrite each other
 * silently under one file, and an image is judged on its header before anything decodes it.
 *
 * The store does not log (the engine `logger` does not exist outside a server): it returns a result.
 */
class CustomAssetStoreTest {

    private fun png(width: Int, height: Int = 2): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", it)
    }.toByteArray()

    private fun newStore(): Pair<CustomAssetStore, Path> {
        val dir = Files.createTempDirectory("custom-store")
        return CustomAssetStore(dir) to dir
    }

    @Test
    fun `a mixed case name is stored lowercase under a valid texture id`() {
        val (store, dir) = newStore()

        val stored = assertIs<CustomAssetStore.Result.Stored>(store.store("Button", png(2)))

        assertEquals("button", stored.safeName)
        assertTrue(Files.isRegularFile(dir.resolve("custom/button.png")))
        assertTrue(TextureIds.isValid("minecraft:gui/custom/${stored.safeName}.png"))
        assertEquals(listOf("button.png"), store.listAssets().map { it.fileName.toString() })
    }

    @Test
    fun `sending the same name again replaces the image`() {
        val (store, dir) = newStore()
        store.store("Button", png(2))

        assertIs<CustomAssetStore.Result.Stored>(store.store("Button", png(4)))

        assertContentEquals(png(4), Files.readAllBytes(dir.resolve("custom/button.png")))
    }

    @Test
    fun `two different names that normalize to the same file are refused without overwrite`() {
        val (store, dir) = newStore()
        val first = png(2)
        store.store("a b", first)

        val rejected = assertIs<CustomAssetStore.Result.Rejected>(store.store("a_b", png(4)))

        assertEquals(CustomAssetStore.Reason.NAME_COLLISION, rejected.reason)
        assertContentEquals(first, Files.readAllBytes(dir.resolve("custom/a_b.png")))
    }

    @Test
    fun `a file without a recorded origin is not overwritten by a different raw name`() {
        val (store, dir) = newStore()
        Files.createDirectories(dir.resolve("custom"))
        val legacy = png(2)
        Files.write(dir.resolve("custom/a_b.png"), legacy)

        val collision = assertIs<CustomAssetStore.Result.Rejected>(store.store("a b", png(4)))
        assertEquals(CustomAssetStore.Reason.NAME_COLLISION, collision.reason)
        assertContentEquals(legacy, Files.readAllBytes(dir.resolve("custom/a_b.png")))

        assertIs<CustomAssetStore.Result.Stored>(store.store("a_b", png(4)))
    }

    @Test
    fun `a legacy file differing only by case is reported, never silently replaced`() {
        val (store, dir) = newStore()
        Files.createDirectories(dir.resolve("custom"))
        val legacy = png(2)
        Files.write(dir.resolve("custom/Button.png"), legacy)

        val rejected = assertIs<CustomAssetStore.Result.Rejected>(store.store("button", png(4)))

        assertEquals(CustomAssetStore.Reason.NAME_COLLISION, rejected.reason)
        assertTrue("Button.png" in rejected.detail, rejected.detail)
        assertContentEquals(legacy, Files.readAllBytes(dir.resolve("custom/Button.png")))
    }

    @Test
    fun `a refusal never leaves a half written state`() {
        val (store, dir) = newStore()

        val notPng = assertIs<CustomAssetStore.Result.Rejected>(store.store("x", byteArrayOf(1, 2, 3)))
        val tooBig = assertIs<CustomAssetStore.Result.Rejected>(store.store("y", png(2) + ByteArray(5 * 1024 * 1024)))

        assertEquals(CustomAssetStore.Reason.NOT_PNG, notPng.reason)
        assertEquals(CustomAssetStore.Reason.TOO_LARGE, tooBig.reason)
        assertTrue(store.listAssets().isEmpty())
        assertTrue(Files.notExists(dir.resolve("custom/x.png")))
    }

    @Test
    fun `an accented name still yields a valid texture id`() {
        val (store, _) = newStore()
        val stored = assertIs<CustomAssetStore.Result.Stored>(store.store("Éclair Bleu", png(2)))
        assertTrue(TextureIds.isValid("minecraft:gui/custom/${stored.safeName}.png"), stored.safeName)
    }

    @Test
    fun `an image of 1 x 100000 pixels is refused on its header, before any decoder sees it`() {
        val (store, _) = newStore()
        val tall = png(1, 100_000)

        val rejected = assertIs<CustomAssetStore.Result.Rejected>(store.store("tall", tall))

        assertEquals(CustomAssetStore.Reason.BAD_DIMENSIONS, rejected.reason)
        assertTrue(store.listAssets().isEmpty())
    }

    @Test
    fun `a header alone is enough to refuse an oversized image, and a 1024 x 1024 one passes`() {
        val (store, _) = newStore()
        val bigHeader = header(100_000, 100_000)
        val rejected = assertIs<CustomAssetStore.Result.Rejected>(store.store("huge", bigHeader))
        assertEquals(CustomAssetStore.Reason.BAD_DIMENSIONS, rejected.reason)

        val limit = PngHeader.dimensions(header(1024, 1024))
        assertNotNull(limit)
        assertTrue(limit.withinLimits)
        assertTrue(!PngHeader.dimensions(header(1025, 1))!!.withinLimits)
    }

    @Test
    fun `the header reader refuses what is not a signature followed by an IHDR`() {
        assertNull(PngHeader.dimensions(ByteArray(0)))
        assertNull(PngHeader.dimensions(header(2, 2).copyOf(23)), "one byte short")
        assertNull(PngHeader.dimensions(header(2, 2).also { it[1] = 0 }), "no signature")
        assertNull(PngHeader.dimensions(header(2, 2).also { it[12] = 'X'.code.toByte() }), "not IHDR")
        assertNull(PngHeader.dimensions(header(2, 2).also { it[11] = 12 }), "IHDR length is 13")
        assertNull(PngHeader.dimensions(header(0, 2)), "zero width")
        assertNull(PngHeader.dimensions(header(-1, 2)), "a width above 2^31 - 1")
    }

    /** One PNG chunk: length, type, data, CRC32 of type + data. */
    private fun chunk(type: String, data: ByteArray = ByteArray(0)): ByteArray {
        val crc = java.util.zip.CRC32().apply { update(type.toByteArray()); update(data) }.value.toInt()
        fun be(value: Int) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
        return be(data.size) + type.toByteArray() + data + be(crc)
    }

    /** [png] cut before its IEND (the last 12 bytes), so a test can insert a chunk. */
    private fun withoutEnd(bytes: ByteArray) = bytes.copyOf(bytes.size - 12)

    @Test
    fun `chunks - text, profile and Exif chunks are stripped from the written image, rendering chunks are kept`() {
        val (store, dir) = newStore()
        val plain = png(2)
        val phys = chunk("pHYs", ByteArray(9))
        // Inserted after IHDR (8 + 25 bytes), where editors put them.
        val exported = plain.copyOf(33) + chunk("iCCP", "sRGB\u0000\u0000xyz".toByteArray()) + phys +
            chunk("tEXt", "Comment\u0000<script>alert(1)</script>".toByteArray()) + chunk("eXIf", ByteArray(6)) +
            plain.copyOfRange(33, plain.size)

        val stored = assertIs<CustomAssetStore.Result.Stored>(store.store("exported", exported))

        val written = Files.readAllBytes(dir.resolve("custom/exported.png"))
        assertEquals(written.size, stored.storedBytes)
        assertTrue(stored.storedBytes < exported.size)
        assertContentEquals(plain.copyOf(33) + phys + plain.copyOfRange(33, plain.size), written)
        val text = String(written, Charsets.ISO_8859_1)
        listOf("iCCP", "tEXt", "eXIf", "<script>").forEach { assertTrue(it !in text, it) }
        assertContentEquals(plain, PngHeader.sanitized(plain))
    }

    @Test
    fun `chunks - a polyglot after IEND, a bad CRC, an unknown critical chunk or a missing IEND is refused`() {
        val (store, dir) = newStore()
        val plain = png(2)
        val refused = mapOf(
            "html after IEND" to plain + "<html><script>alert(1)</script>".toByteArray(),
            "a second IEND" to plain + chunk("IEND"),
            "unknown critical chunk" to withoutEnd(plain) + chunk("XHTM", ByteArray(4)) + chunk("IEND"),
            "type not made of letters" to withoutEnd(plain) + chunk("t3Xt", ByteArray(4)) + chunk("IEND"),
            "bad CRC of a dropped chunk" to withoutEnd(plain) + chunk("tEXt", ByteArray(4)).also { it[it.size - 1]++ } + chunk("IEND"),
            "no IEND" to withoutEnd(plain),
            "bad CRC" to plain.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() },
            "length past the end" to withoutEnd(plain) + byteArrayOf(0x7F, 0, 0, 0) + "IEND".toByteArray(),
            "IEND with data" to withoutEnd(plain) + chunk("IEND", ByteArray(1)),
        )
        refused.forEach { (what, bytes) ->
            assertNull(PngHeader.sanitized(bytes), what)
            assertEquals(CustomAssetStore.Reason.NOT_PNG, assertIs<CustomAssetStore.Result.Rejected>(store.store("p", bytes)).reason, what)
        }
        assertTrue(Files.notExists(dir.resolve("custom/p.png")))
    }

    @Test
    fun `chunks - a kept chunk must have the length the specification gives it`() {
        val plain = png(2)
        fun with(type: String, size: Int) = withoutEnd(plain) + chunk(type, ByteArray(size)) + chunk("IEND")
        listOf("tIME" to 4 * 1024 * 1024, "tIME" to 8, "gAMA" to 5, "sRGB" to 0, "pHYs" to 10, "cHRM" to 31,
            "sBIT" to 5, "bKGD" to 7, "tRNS" to 257, "PLTE" to 4, "PLTE" to 771).forEach { (type, size) ->
            assertNull(PngHeader.sanitized(with(type, size)), "$type of $size bytes")
        }
        listOf("tIME" to 7, "gAMA" to 4, "sRGB" to 1, "pHYs" to 9, "cHRM" to 32, "sBIT" to 4, "bKGD" to 6,
            "tRNS" to 256, "PLTE" to 768).forEach { (type, size) ->
            assertNotNull(PngHeader.sanitized(with(type, size)), "$type of $size bytes")
        }
    }

    @Test
    fun `an image is written through a temporary file that does not stay behind`() {
        val (store, dir) = newStore()
        store.store("first", png(2))
        store.store("first", png(4))

        assertEquals(listOf("first.png"), Files.list(dir.resolve("custom")).use { files -> files.map { it.fileName.toString() }.toList() })
        assertContentEquals(png(4), Files.readAllBytes(dir.resolve("custom/first.png")))
    }

    companion object {
        /** The first 24 bytes of a PNG announcing [width] x [height]: signature, chunk length 13, `IHDR`, the two sizes. */
        fun header(width: Int, height: Int): ByteArray {
            fun be(value: Int) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
            return byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + be(13) + "IHDR".toByteArray() + be(width) + be(height)
        }
    }
}
