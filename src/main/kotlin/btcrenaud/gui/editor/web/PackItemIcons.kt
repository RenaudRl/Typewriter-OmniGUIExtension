package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.reader.CraftEnginePackReader
import btcrenaud.gui.resourcepack.reader.ItemsAdderPackReader
import btcrenaud.gui.resourcepack.reader.NexoPackReader
import btcrenaud.gui.resourcepack.reader.PackIconResolver
import btcrenaud.gui.resourcepack.reader.PackItemId
import btcrenaud.gui.resourcepack.reader.PackPlugin
import btcrenaud.gui.resourcepack.reader.PackReader
import btcrenaud.gui.resourcepack.reader.PackReaders
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import org.bukkit.Bukkit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The flat icons of the custom items of the pack plugins (CraftEngine, Nexo, ItemsAdder) for `GET /item-textures?id=`,
 * so that the editor does not show the placeholder of the base material. [available] is true when at least one
 * [PackReader] was found at the start of the host; the first reader that knows an id and finds its PNG answers.
 *
 * Thread rules: [PackReader.describe] (the plugin's API) runs on the global region through [globalThread]; the files are
 * read on the IO dispatcher; no Ktor thread calls the plugin or the disk. The ids are [PackItemId]s, so no path reaches
 * a reader from the client.
 *
 * Answers, found or not, are kept in a memory cache of at most [capacity] entries (least recently used out), never on
 * disk. An answer that depends on a failure (a read that threw, a plugin call that threw or timed out) is NOT kept:
 * it is answered as absent for this request and asked again at the next one. A missing icon is kept [MISSING_TTL_NANOS]
 * only: Nexo loads its items asynchronously after the host starts and fires no load event, so an icon asked before the
 * end of that load would otherwise stay absent until the next pack rebuild. [now] is the clock, in nanoseconds.
 */
internal class PackItemIcons(
    private val readers: List<PackReader>,
    private val globalThread: GlobalThread,
    private val capacity: Int = CACHE_CAPACITY,
    private val now: () -> Long = System::nanoTime,
) {
    /** [expiresAt] is null for a found icon, which only a rebuild ([forget]) changes. */
    private class Cached(val png: ByteArray?, val expiresAt: Long?) {
        fun fresh(now: Long): Boolean = expiresAt == null || now - expiresAt < 0 // a difference: nanoTime may wrap
    }

    // access-ordered: a read refreshes the entry, so a flood of unknown ids evicts the other unknown ids first
    private val cache = object : LinkedHashMap<PackItemId, Cached>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PackItemId, Cached>): Boolean = size > capacity
    }

    private val reflectionReported = AtomicBoolean()
    private val readFailureReported: MutableSet<String> = ConcurrentHashMap.newKeySet()

    val available: Boolean get() = readers.isNotEmpty()

    /** Entries held, negative answers included. */
    val cachedCount: Int get() = synchronized(cache) { cache.size }

    /** True when [png] answers [id] from memory, without asking a plugin or reading a file. */
    fun isCached(id: PackItemId): Boolean = synchronized(cache) { id in cache }

    /** Drops every answer, found or not: the pack plugin rebuilt its pack, so a texture may have appeared or changed. */
    fun forget() = synchronized(cache) { cache.clear() }

    /** The PNG of the icon of [id], or null when there is none or [available] is false. */
    suspend fun png(id: PackItemId): ByteArray? {
        if (!available) return null
        synchronized(cache) { cache[id] }?.takeIf { it.fresh(now()) }?.let { return it.png }
        var failed = false
        for (reader in readers) {
            val hint = try {
                globalThread.run { reader.describe(id) }
            } catch (_: TimeoutCancellationException) {
                failed = true
                continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failed = true
                reportPluginFailure(reader, failure)
                continue
            } catch (failure: LinkageError) {
                failed = true
                reportPluginFailure(reader, failure)
                continue
            } ?: continue
            val png = try {
                // one source set per request: a zip is opened once for all the entries the resolver reads, then closed
                withContext(Dispatchers.IO) { reader.files().use { PackIconResolver.icon(it, id, hint) } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failed = true
                reportReadFailure(reader, id, failure)
                continue
            }
            readFailureReported.remove(reader.pluginName) // it reads again: the next failure is news
            if (png != null) {
                remember(id, png)
                return png
            }
        }
        if (!failed) remember(id, null)
        return null
    }

    private fun remember(id: PackItemId, png: ByteArray?) {
        synchronized(cache) { cache[id] = Cached(png, if (png == null) now() + MISSING_TTL_NANOS else null) }
    }

    /** Once per plugin until it reads again: a damaged pack.zip would otherwise log one line per request. */
    private fun reportReadFailure(reader: PackReader, id: PackItemId, failure: Exception) {
        if (!readFailureReported.add(reader.pluginName)) return
        logger.warning("[OmniGUI] The ${reader.pluginName} icon '${id.value}' could not be read: ${failure.message} (further read failures of ${reader.pluginName} are not logged until it reads again.)")
    }

    /** Once per host: a plugin update that changed its API would otherwise fill the log with one line per icon. */
    private fun reportPluginFailure(reader: PackReader, failure: Throwable) {
        if (!reflectionReported.compareAndSet(false, true)) return
        val cause = failure.cause ?: failure // a reflective call wraps what the plugin threw
        logger.warning("[OmniGUI] ${reader.pluginName} did not answer the editor's icon lookup (${cause.javaClass.simpleName}: ${cause.message}); icons of its items are not shown until it answers.")
    }

    companion object {
        const val CACHE_CAPACITY = 1024

        /** How long a missing icon is remembered: long enough to absorb a page that asks the same id many times, short enough to see a late plugin load. */
        val MISSING_TTL_NANOS: Long = java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
        private const val INITIAL_CAPACITY = 64
        private const val LOAD_FACTOR = 0.75f

        fun absent() = PackItemIcons(emptyList(), GlobalThread.Inline)

        /**
         * The pack plugins enabled right now, by name. The only place that asks the plugin manager: the initializer calls
         * it BEFORE it hops to the IO dispatcher (its own thread, like its other Bukkit lookups), never from a request
         * or from an IO thread. The reflection that follows ([discover]) does not touch Bukkit.
         */
        fun resolvePlugins(): Map<String, PackPlugin> {
            val manager = Bukkit.getPluginManager()
            return listOf(CraftEnginePackReader.PLUGIN, NexoPackReader.PLUGIN, ItemsAdderPackReader.PLUGIN).mapNotNull { name ->
                manager.getPlugin(name)?.takeIf { manager.isPluginEnabled(it) }
                    ?.let { name to PackPlugin(it.javaClass.classLoader, it.dataFolder.toPath()) }
            }.toMap()
        }

        /** The readers of the [plugins] [resolvePlugins] found. */
        fun discover(globalThread: GlobalThread, plugins: Map<String, PackPlugin>): PackItemIcons =
            PackItemIcons(PackReaders.discover(plugins::get), globalThread)
    }
}
