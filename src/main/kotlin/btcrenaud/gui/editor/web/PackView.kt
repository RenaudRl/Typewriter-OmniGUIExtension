package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry

/**
 * A [ResourcePackRegistry] the editor's Ktor threads may read.
 *
 * `ResourcePackRegistry` asks every provider `isAvailable()` on each merged view, and the plugin adapters answer it
 * with `Bukkit.getPluginManager().isPluginEnabled(...)`: a Bukkit call. [view] therefore asks once on the global thread
 * (answers kept [AVAILABILITY_TTL_MILLIS], so a page full of previews costs one hop) and hands back a registry whose
 * providers repeat that answer; what they read after that (snapshots, files) is not Bukkit.
 */
internal class PackView(
    private val registry: ResourcePackRegistry,
    private val globalThread: GlobalThread,
    /** The pack's own textures (Vanilla theme): read from disk, not Bukkit, so always available; kept out of [registry], which titles read on game threads. */
    private val standalone: ResourcePackProvider? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Probe(val at: Long, val availableIds: Set<String>)

    @Volatile
    private var probe: Probe? = null

    suspend fun view(): ResourcePackRegistry {
        val availableIds = availableIds()
        return ResourcePackRegistry().also { view ->
            registry.getAllProviders().forEach { view.register(Probed(it, it.providerId in availableIds)) }
            standalone?.let(view::register)
            registry.getExternalGlyphs().forEach(view::registerExternalGlyph)
        }
    }

    private suspend fun availableIds(): Set<String> {
        probe?.takeIf { clock() - it.at < AVAILABILITY_TTL_MILLIS }?.let { return it.availableIds }
        val ids = globalThread.run { registry.getAllProviders().filter { it.isAvailable() }.map { it.providerId }.toSet() }
        probe = Probe(clock(), ids)
        return ids
    }

    /** A provider with its availability frozen: the Bukkit question was asked elsewhere. */
    private class Probed(private val inner: ResourcePackProvider, private val available: Boolean) : ResourcePackProvider by inner {
        override fun isAvailable(): Boolean = available
    }

    companion object {
        const val AVAILABILITY_TTL_MILLIS = 2_000L
    }
}
