package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.DEFAULT_TEXT_ALPHABETS
import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import net.kyori.adventure.key.InvalidKeyException
import net.kyori.adventure.key.Key
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.imageio.ImageIO

/** Where the definition of a font and the PNGs of its `bitmap` providers come from. */
interface AlphabetSource {
    /** Content of `assets/<ns>/font/<path>.json`, or null. */
    fun font(key: Key): String?

    /** Bytes of the PNG a provider's `file` designates (`ns:path.png`), or null. */
    fun texture(file: String): ByteArray?

    /**
     * Fingerprint (modification time, size) of the font [key] on disk, null when it is absent.
     * A source without one keeps the default: its alphabets are never judged stale.
     */
    fun fontStamp(key: Key): Long? = null

    /** Fingerprint of the PNG designated by [file], like [fontStamp]. */
    fun textureStamp(file: String): Long? = null
}

/**
 * A text alphabet: a base font (`minecraft:default`, or `uicore:text/d0` from a resource pack) that defines `A`.
 *
 * @property providers the providers of the font as the pack declares them, raw material of the
 * derived fonts ([btcrenaud.gui.editor.assets.GuiFontSet.deriveLine]).
 * @property advances cursor advance per codepoint, as the client computes it: the first provider
 * that defines a character wins.
 */
class TextAlphabet(val key: Key, val providers: JsonArray, val advances: Map<Int, Int>) {

    companion object {
        /**
         * Reads an alphabet from the definition [fontJson] of the font [key]. A `bitmap` provider whose
         * PNG is missing is skipped (its characters then have no known advance); null if the JSON is
         * unreadable or has no providers.
         */
        fun parse(key: Key, fontJson: String, texture: (String) -> ByteArray?): TextAlphabet? {
            val providers = runCatching {
                JsonParser.parseString(fontJson).asJsonObject.getAsJsonArray("providers")
            }.getOrNull() ?: return null
            val advances = LinkedHashMap<Int, Int>()
            for (provider in providers.mapNotNull { it as? JsonObject }) {
                when (provider.get("type")?.takeIf { it.isJsonPrimitive }?.asString) {
                    "space" -> spaceAdvances(provider, advances)
                    "bitmap" -> bitmapAdvances(provider, texture, advances)
                }
            }
            // A drawing font (frame pieces in the private-use area) does not write text.
            val definesA = providers.mapNotNull { it as? JsonObject }.any { provider ->
                provider.get("type")?.takeIf { it.isJsonPrimitive }?.asString == "bitmap" &&
                    provider.getAsJsonArray("chars")?.any { it.isJsonPrimitive && 'A' in it.asString } == true
            }
            if (!definesA) return null
            return TextAlphabet(key, providers, advances)
        }

        private fun spaceAdvances(provider: JsonObject, into: MutableMap<Int, Int>) {
            val advances = provider.get("advances")?.takeIf { it.isJsonObject }?.asJsonObject ?: return
            for ((char, advance) in advances.entrySet()) {
                if (char.isEmpty() || !advance.isJsonPrimitive) continue
                into.putIfAbsent(char.codePointAt(0), advance.asDouble.toInt())
            }
        }

        /** Provider grid: `chars.size` rows x codepoints of `chars[0]` columns, declared height. */
        private fun bitmapAdvances(provider: JsonObject, texture: (String) -> ByteArray?, into: MutableMap<Int, Int>) {
            val file = provider.get("file")?.takeIf { it.isJsonPrimitive }?.asString ?: return
            val rows = provider.get("chars")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.map { it.asString.codePoints().toArray() }
                ?.takeIf { it.isNotEmpty() && it.first().isNotEmpty() } ?: return
            val height = provider.get("height")?.takeIf { it.isJsonPrimitive }?.asInt ?: DEFAULT_BITMAP_HEIGHT
            val image = texture(file)?.let { ImageIO.read(ByteArrayInputStream(it)) } ?: return
            val columns = rows.first().size
            rows.forEachIndexed { row, codepoints ->
                codepoints.forEachIndexed { column, codepoint ->
                    if (codepoint == 0 || codepoint in into) return@forEachIndexed
                    into[codepoint] = BitmapGlyphWidth.metrics(image, rows.size, columns, height, row, column).advance
                }
            }
        }

        /** Height of a `bitmap` provider that declares none (client value). */
        private const val DEFAULT_BITMAP_HEIGHT = 8
    }
}

/**
 * The alphabet of the Vanilla client font, `minecraft:default`, available on every server.
 *
 * Its providers and the advance of every character are embedded (`vanilla-alphabet.json`),
 * measured once on the client 26.3 textures with the client's own rule ([BitmapGlyphWidth]):
 * the pack of the server needs no copy of the vanilla textures to align a text. The line fonts
 * derived from it point to the `minecraft:font` textures, which every client already has.
 */
object VanillaAlphabet {

    val KEY: Key = Key.key("minecraft", "default")

    private const val RESOURCE = "/btcrenaud/gui/fonts/vanilla-alphabet.json"

    val alphabet: TextAlphabet by lazy { load() }

    private fun load(): TextAlphabet {
        val stream = VanillaAlphabet::class.java.getResourceAsStream(RESOURCE)
            ?: error("Missing embedded resource $RESOURCE")
        val root = stream.bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
        // The space provider FIRST, as in the client's `minecraft:default`: the ascii sheet also lists U+0020, an empty
        // cell the client advances by 1 px, and the first provider that defines a character wins. Last, every space of
        // a <gui_line> drew 3 px narrower than measured and pushed what followed it to the left (bench 2026-10-30).
        val providers = JsonArray().apply {
            add(root.getAsJsonObject("space"))
            root.getAsJsonArray("providers").forEach(::add)
        }
        val advances = root.getAsJsonObject("advances").entrySet()
            .associate { (codepoint, advance) -> codepoint.toInt() to advance.asInt } +
            root.getAsJsonObject("space").getAsJsonObject("advances").entrySet()
                .associate { (char, advance) -> char.codePointAt(0) to advance.asInt }
        return TextAlphabet(KEY, providers, advances)
    }
}

/**
 * The known text alphabets, read from the server packs and kept in memory.
 *
 * Reading an alphabet opens files: [load] and [find] are reserved to non-game threads (pack
 * generation, editor requests, validation). Rendering a title only goes through [cachedOrWarmUp],
 * which never touches the disk on the calling thread. [VanillaAlphabet] is embedded: always
 * available, never read from disk.
 *
 * An alphabet keeps the fingerprint of the files it came from: a regenerated pack is re-read on the
 * next [find], or in the background after a [cachedOrWarmUp] (at most one check per [RECHECK_NANOS]
 * and per key); a title opening during that re-read keeps the old alphabet.
 */
object TextAlphabets {

    /** Minimum delay between two fingerprint checks of the same alphabet by [cachedOrWarmUp]. */
    private val RECHECK_NANOS = TimeUnit.SECONDS.toNanos(5)

    /**
     * A read alphabet, with its [source] and the fingerprint of its files at read time.
     * shortcut: the fingerprint is taken after the read, a change in between is only seen at the next one.
     */
    private class Loaded(val alphabet: TextAlphabet, val source: AlphabetSource) {
        val stamp: List<Long?> = stampOf(source, alphabet)
        private val checkedAt = AtomicLong(System.nanoTime())

        fun isStale(): Boolean = stampOf(source, alphabet) != stamp

        /** True for a single caller per [RECHECK_NANOS] delay. */
        fun claimCheck(): Boolean {
            val last = checkedAt.get()
            val now = System.nanoTime()
            return now - last >= RECHECK_NANOS && checkedAt.compareAndSet(last, now)
        }
    }

    private fun stampOf(source: AlphabetSource, alphabet: TextAlphabet): List<Long?> =
        listOf(source.fontStamp(alphabet.key)) + alphabet.providers
            .mapNotNull { it as? JsonObject }
            .filter { it.get("type")?.takeIf(JsonElement::isJsonPrimitive)?.asString == "bitmap" }
            .mapNotNull { it.get("file")?.takeIf(JsonElement::isJsonPrimitive)?.asString }
            .map(source::textureStamp)

    private val loaded = ConcurrentHashMap<Key, Loaded>()
    private val attempted = ConcurrentHashMap.newKeySet<Key>()
    private val warned = ConcurrentHashMap.newKeySet<Key>()
    @Volatile
    private var scope = newScope()

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Forgets everything read or attempted and cancels the reads in flight. For the shutdown of the
     * extension (and a reload): a key whose first read failed was never tried again, and the
     * background reads outlived the classloader that started them. The object stays usable afterwards.
     */
    fun shutdown() {
        scope.cancel()
        scope = newScope()
        attempted.clear()
        loaded.clear()
        warned.clear()
    }

    private fun builtIn(key: Key): TextAlphabet? = if (key == VanillaAlphabet.KEY) VanillaAlphabet.alphabet else null

    /** The alphabet already read, without any disk read. */
    fun cached(key: Key): TextAlphabet? = builtIn(key) ?: loaded[key]?.alphabet

    /**
     * Re-reads [key] from disk and updates the cache. A missing alphabet is reported once ([warn]):
     * the pack and the titles do without it, which asks the author to act. A failed re-read of an
     * already known alphabet returns and keeps the old one.
     */
    fun load(
        key: Key,
        source: AlphabetSource = CraftEnginePackRoots,
        warn: (String) -> Unit = { logger.warning(it) },
    ): TextAlphabet? {
        builtIn(key)?.let { return it }
        attempted.add(key)
        val read = runCatching { source.font(key)?.let { TextAlphabet.parse(key, it, source::texture) } }
        val alphabet = read.getOrNull()
        if (alphabet != null) {
            loaded[key] = Loaded(alphabet, source)
            warned.remove(key)
        } else {
            // A failed reload (pack being rewritten) keeps the previous alphabet; it is rechecked later.
            loaded[key]?.let { return it.alphabet }
            if (warned.add(key)) {
                val cause = read.exceptionOrNull()?.let { " (${it.message})" }.orEmpty()
                warn("[GUI] Text alphabet '${key.asString()}' not found or unreadable in the CraftEngine packs$cause: the <gui_line> tags using it stay on the title line.")
            }
        }
        return alphabet
    }

    /** The cache while the files are unchanged, otherwise a read. Non-game threads only. */
    fun find(key: Key): TextAlphabet? {
        builtIn(key)?.let { return it }
        val known = loaded[key]
        if (known != null && !known.isStale()) return known.alphabet
        return load(key, known?.source ?: CraftEnginePackRoots)
    }

    /**
     * The cache; on a miss, starts the read in the background (once per key) and returns null.
     * The title displayed during that read keeps its text on the title line. A cached alphabet is
     * returned as is, and re-checked in the background when its last check is old.
     */
    fun cachedOrWarmUp(key: Key): TextAlphabet? {
        builtIn(key)?.let { return it }
        val known = loaded[key]
        if (known == null) {
            if (attempted.add(key)) scope.launch { load(key) }
            return null
        }
        if (known.claimCheck()) scope.launch { find(key) }
        return known.alphabet
    }

    /**
     * Reads [keys] in the background, so the first title that opens finds its alphabets in memory.
     * [source] is where they are read from: the CraftEngine packs unless a test says otherwise.
     */
    @JvmOverloads // keeps the pre-`source` JVM signature for extensions compiled against it
    fun warmUp(keys: Collection<Key>, source: AlphabetSource = CraftEnginePackRoots) {
        keys.filter { it != VanillaAlphabet.KEY && !loaded.containsKey(it) && attempted.add(it) }
            .forEach { key -> scope.launch { load(key, source) } }
    }

    /** The alphabets of `GuiConfigEntry.textAlphabets`, in configuration order; an invalid key is dropped. */
    fun configured(): List<Key> {
        val raw = runCatching { Query.find<GuiConfigEntry>().firstOrNull()?.textAlphabets }.getOrNull()
            ?: DEFAULT_TEXT_ALPHABETS
        return raw.mapNotNull { value ->
            try {
                Key.key(value)
            } catch (_: InvalidKeyException) {
                logger.warning("[GUI] GuiConfigEntry.textAlphabets: '$value' is not a font key (namespace:path), ignored.")
                null
            }
        }
    }
}
