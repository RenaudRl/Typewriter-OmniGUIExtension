package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.assets.PngHeader
import com.typewritermc.engine.paper.logger
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The id of a vanilla material icon as the front writes it in `/materials/<id>.png`: `[a-z0-9_]{1,64}`. Nothing else
 * can be built, so a value of this type can never carry a path.
 */
@JvmInline
internal value class MaterialIconId private constructor(val value: String) {
    companion object {
        private val SHAPE = Regex("[a-z0-9_]{1,64}")

        /** The id, or null when [raw] is not exactly one. */
        fun parse(raw: String?): MaterialIconId? = raw?.takeIf(SHAPE::matches)?.let(::MaterialIconId)
    }
}

/**
 * The material icons that Typewriter's own web panel ships (`web/assets/assets/materials/<id>.png` in its jar), served to
 * the editor without a single copy of them in OmniGUI. They are read through [loader], the class loader of the
 * Typewriter plugin, which the caller resolves ONCE on the thread that starts the host: this class calls no Bukkit API,
 * so a request thread never touches the server.
 *
 * [available] is the result of a probe on `stone` made when this object is built. When it fails (no loader, a
 * Typewriter built without its panel, a shaded jar) nothing at all is served: [png] answers null for every id.
 *
 * Only a PNG signature and at most [MAX_ICON_BYTES] are accepted. The answers, found or not, are kept in a memory cache
 * bounded to [capacity] entries (least recently used out) and never written to disk. [png] blocks on the jar: call it off
 * the Ktor event loop.
 */
internal class TypewriterIcons(
    private val loader: ClassLoader?,
    private val capacity: Int = CACHE_CAPACITY,
    private val warn: (String) -> Unit = { logger.warning(it) },
) {
    private val readFailureReported = AtomicBoolean(false)

    // access-ordered: a read refreshes the entry, so a flood of unknown ids evicts the other unknown ids first
    private val cache = object : LinkedHashMap<MaterialIconId, ByteArray?>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MaterialIconId, ByteArray?>): Boolean = size > capacity
    }

    val available: Boolean = lookup(PROBE) != null

    /** Entries held, negative answers included. */
    val cachedCount: Int get() = synchronized(cache) { cache.size }

    /** The PNG of [id], or null when there is none or [available] is false. */
    fun png(id: MaterialIconId): ByteArray? = if (available) lookup(id) else null

    private fun lookup(id: MaterialIconId): ByteArray? {
        synchronized(cache) { if (cache.containsKey(id)) return cache[id] }
        // Two requests may load the same icon at once: both read the same bytes, the second put changes nothing.
        val loaded = try {
            load(id)
        } catch (failure: IOException) {
            // Transient: answered as absent for this request only, never cached as if the icon did not exist.
            // One warning, then silence until a read works again: a closed jar would log once per icon request.
            if (readFailureReported.compareAndSet(false, true)) {
                warn("[OmniGUI] The Typewriter icon '${id.value}' could not be read: ${failure.message} (further read failures are not logged until it reads again.)")
            }
            return null
        }
        readFailureReported.set(false) // it reads again: the next failure is news
        synchronized(cache) { cache[id] = loaded }
        return loaded
    }

    /** The icon, or null when it is proven absent (no resource, bad signature, too large); throws on a read failure. */
    private fun load(id: MaterialIconId): ByteArray? {
        val bytes = loader?.getResourceAsStream("$ROOT/${id.value}.png")?.use { it.readNBytes(MAX_ICON_BYTES + 1) }
        return bytes?.takeIf { it.size <= MAX_ICON_BYTES && PngHeader.hasSignature(it) }
    }

    companion object {
        /** Where Typewriter's jar keeps its panel's material icons (checked in the 0.9.0-beta-177 jar). */
        const val ROOT = "web/assets/assets/materials"

        /** The largest icon of the beta-177 jar is 15 KB. */
        const val MAX_ICON_BYTES = 64 * 1024
        const val CACHE_CAPACITY = 4096
        private const val INITIAL_CAPACITY = 64
        private const val LOAD_FACTOR = 0.75f
        private val PROBE = requireNotNull(MaterialIconId.parse("stone"))

        /** No Typewriter panel: [available] is false and nothing is served. */
        fun absent(): TypewriterIcons = TypewriterIcons(null)
    }
}
