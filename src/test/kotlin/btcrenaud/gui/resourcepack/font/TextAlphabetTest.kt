package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.EngineLoggerStub
import net.kyori.adventure.key.Key
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Alphabet advances follow the client: first provider wins, `chars` grid, `height` scale. */
class TextAlphabetTest {

    /** 8x8 px, 2x2 grid of 4x4 cells; the columns of [opaqueX] (one per cell) carry an opaque pixel. */
    private fun sheet(vararg opaqueX: Int?): ByteArray {
        val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
        opaqueX.forEachIndexed { cell, x ->
            if (x != null) image.setRGB((cell % 2) * 4 + x, (cell / 2) * 4, 0xFFFFFFFF.toInt())
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "PNG", it) }.toByteArray()
    }

    private fun fontJson(vararg providers: String) = """{"providers":[${providers.joinToString(",")}]}"""

    private fun bitmap(file: String, height: Int, vararg rows: String) =
        """{"type":"bitmap","file":"$file","ascent":7,"height":$height,"chars":[${rows.joinToString(",") { "\"$it\"" }}]}"""

    private val key = Key.key("test", "d0")

    @Test
    fun `a bitmap advance is the last opaque column plus one pixel of spacing`() {
        val pngs = mapOf("test:a.png" to sheet(2, 0, null, 3))
        val alphabet = assertNotNull(
            TextAlphabet.parse(key, fontJson(bitmap("test:a.png", 4, "Ab", "cd")), pngs::get),
        )
        assertEquals(mapOf('A'.code to 4, 'b'.code to 2, 'c'.code to 1, 'd'.code to 5), alphabet.advances)
    }

    @Test
    fun `the declared height scales the cell`() {
        // 4 px cells drawn on 8: an opaque column of width 2 advances by 4 + 1.
        val pngs = mapOf("test:a.png" to sheet(1, null, null, null))
        val alphabet = assertNotNull(TextAlphabet.parse(key, fontJson(bitmap("test:a.png", 8, "Ab", "cd")), pngs::get))
        assertEquals(5, alphabet.advances['A'.code])
    }

    @Test
    fun `the first provider that defines a character wins`() {
        val pngs = mapOf("test:a.png" to sheet(2, 0, null, 3))
        val shifts = """{"type":"space","advances":{" ":4,"A":9}}"""
        val alphabet = assertNotNull(
            TextAlphabet.parse(key, fontJson(shifts, bitmap("test:a.png", 4, "Ab", "cd")), pngs::get),
        )
        assertEquals(4, alphabet.advances[' '.code])
        assertEquals(9, alphabet.advances['A'.code], "the space provider comes before the bitmap")
        assertEquals(2, alphabet.advances['b'.code])
    }

    @Test
    fun `a bitmap without a texture is skipped, the other providers are still read`() {
        val shifts = """{"type":"space","advances":{" ":4}}"""
        val alphabet = assertNotNull(TextAlphabet.parse(key, fontJson(shifts, bitmap("test:absent.png", 4, "Ab", "cd")), { null }))
        assertEquals(mapOf(' '.code to 4), alphabet.advances)
    }

    @Test
    fun `providers are kept as is to derive a font`() {
        val shifts = """{"type":"space","advances":{" ":4}}"""
        val alphabet = assertNotNull(TextAlphabet.parse(key, fontJson(shifts, bitmap("test:absent.png", 4, "Ab", "cd")), { null }))
        assertEquals(2, alphabet.providers.size())
    }

    @Test
    fun `a font without the letter A is a drawing font, not an alphabet`() {
        val shifts = """{"type":"space","advances":{" ":4}}"""
        assertNull(TextAlphabet.parse(key, fontJson(shifts, bitmap("test:absent.png", 4, "xy", "zw")), { null }))
    }

    @Test
    fun `unreadable JSON gives no alphabet`() {
        assertNull(TextAlphabet.parse(key, "not json", { null }))
        assertNull(TextAlphabet.parse(key, """{"no_providers":1}""", { null }))
    }

    // ─── Vanilla alphabet ─────────────────────────────────────────────────────

    @Test
    fun `the vanilla alphabet is built in and measured like the client`() {
        val vanilla = VanillaAlphabet.alphabet
        assertEquals(VanillaAlphabet.KEY, vanilla.key)
        assertSame(vanilla, TextAlphabets.cached(VanillaAlphabet.KEY))
        assertSame(vanilla, TextAlphabets.find(VanillaAlphabet.KEY))
        assertSame(vanilla, TextAlphabets.cachedOrWarmUp(VanillaAlphabet.KEY))
        // Measured on ascii.png of the 26.3 client: the rightmost opaque column + 1.
        assertEquals(4, vanilla.advances[' '.code])
        assertEquals(6, vanilla.advances['A'.code])
        assertEquals(2, vanilla.advances['i'.code])
        assertEquals(3, vanilla.advances['l'.code])
        assertEquals(5, vanilla.advances['f'.code])
        assertEquals(7, vanilla.advances['@'.code])
    }

    @Test
    fun `the vanilla brackets and braces advance by 4, not 5`() {
        // The two font-width tables of the BTC code disagreed on ( ) { }; the texture says 3 opaque columns.
        for (char in "(){}[]") assertEquals(4, VanillaAlphabet.alphabet.advances[char.code], "'$char'")
        for (char in "<>fk") assertEquals(5, VanillaAlphabet.alphabet.advances[char.code], "'$char'")
    }

    @Test
    fun `the vanilla alphabet covers accented letters and defines A`() {
        val vanilla = VanillaAlphabet.alphabet
        for (char in "éèêàçùôîïœ€") assertNotNull(vanilla.advances[char.code], "'$char'")
        assertEquals(true, vanilla.providers.any { it.asJsonObject.get("type").asString == "bitmap" })
    }

    // ─── cache ────────────────────────────────────────────────────────────────

    private val alphabetFont = fontJson(bitmap("test:absent.png", 4, "Ab", "cd"))

    private fun source(font: String?) = object : AlphabetSource {
        override fun font(key: Key) = font
        override fun texture(file: String): ByteArray? = null
    }

    @Test
    fun `a loaded alphabet is kept in memory`() {
        val loadedKey = Key.key("test", "cache_ok")
        val alphabet = assertNotNull(TextAlphabets.load(loadedKey, source(alphabetFont), warn = {}))
        assertSame(alphabet, TextAlphabets.cached(loadedKey))
    }

    /** A source whose font and texture each have a fingerprint the test can vary. */
    private class StampedSource(var font: String, var fontStamp: Long, var textureStamp: Long) : AlphabetSource {
        override fun font(key: Key) = font
        override fun texture(file: String): ByteArray? = null
        override fun fontStamp(key: Key) = fontStamp
        override fun textureStamp(file: String) = textureStamp
    }

    @Test
    fun `an alphabet whose files did not change is not read again`() {
        val stable = Key.key("test", "cache_stable")
        val alphabet = assertNotNull(TextAlphabets.load(stable, StampedSource(alphabetFont, 1, 1), warn = {}))
        assertSame(alphabet, TextAlphabets.find(stable))
        assertSame(alphabet, TextAlphabets.find(stable))
    }

    @Test
    fun `a source without a fingerprint never makes its alphabets stale`() {
        val opaque = Key.key("test", "cache_opaque")
        val alphabet = assertNotNull(TextAlphabets.load(opaque, source(alphabetFont), warn = {}))
        assertSame(alphabet, TextAlphabets.find(opaque))
    }

    @Test
    fun `a regenerated pack is read again when the font changes`() {
        val regenerated = Key.key("test", "cache_regenerated")
        val source = StampedSource(alphabetFont, 1, 1)
        val before = assertNotNull(TextAlphabets.load(regenerated, source, warn = {}))
        assertNull(before.advances[' '.code])

        source.font = fontJson("""{"type":"space","advances":{" ":4}}""", bitmap("test:absent.png", 4, "Ab", "cd"))
        source.fontStamp = 2
        val after = assertNotNull(TextAlphabets.find(regenerated))

        assertEquals(4, after.advances[' '.code])
        assertSame(after, TextAlphabets.cached(regenerated))
        assertSame(after, TextAlphabets.find(regenerated), "once re-read, the alphabet is stable again")
    }

    @Test
    fun `a regenerated pack is read again when a texture changes`() {
        val retextured = Key.key("test", "cache_retextured")
        val source = StampedSource(alphabetFont, 1, 1)
        val before = assertNotNull(TextAlphabets.load(retextured, source, warn = {}))

        source.textureStamp = 2

        assertNotSame(before, TextAlphabets.find(retextured))
    }

    @Test
    fun `a missing alphabet is reported only once`() {
        val missing = Key.key("test", "cache_absent")
        val warnings = mutableListOf<String>()
        assertNull(TextAlphabets.load(missing, source(null), warn = warnings::add))
        assertNull(TextAlphabets.load(missing, source(null), warn = warnings::add))
        assertEquals(1, warnings.size)
        assertNull(TextAlphabets.cached(missing))
    }

    @Test
    fun `a failed reload keeps the previous alphabet`() {
        val flaky = Key.key("test", "cache_flaky")
        val warnings = mutableListOf<String>()
        assertNull(TextAlphabets.load(flaky, source(null), warn = warnings::add))
        val alphabet = assertNotNull(TextAlphabets.load(flaky, source(alphabetFont), warn = warnings::add))

        assertSame(alphabet, TextAlphabets.load(flaky, source(null), warn = warnings::add))
        assertSame(alphabet, TextAlphabets.cached(flaky))
        assertEquals(1, warnings.size, "only the first failure, with no known alphabet, is reported")
    }

    @Test
    fun `shutdown forgets the alphabets read`() {
        val gone = Key.key("test", "cache_shutdown")
        assertNotNull(TextAlphabets.load(gone, source(alphabetFont), warn = {}))
        TextAlphabets.shutdown()
        assertNull(TextAlphabets.cached(gone))
    }

    @Test
    fun `a key whose first read failed is read again after a shutdown`() {
        EngineLoggerStub.install()
        val retried = Key.key("test", "cache_retry")
        val reads = Semaphore(0)
        val failing = object : AlphabetSource {
            override fun font(key: Key): String? = null.also { reads.release() }
            override fun texture(file: String): ByteArray? = null
        }
        TextAlphabets.warmUp(listOf(retried), failing)
        assertTrue(reads.tryAcquire(10, TimeUnit.SECONDS), "first read")

        TextAlphabets.shutdown()
        TextAlphabets.warmUp(listOf(retried), failing)
        assertTrue(reads.tryAcquire(10, TimeUnit.SECONDS), "a failed key is attempted again once the attempts are forgotten")
    }
}
