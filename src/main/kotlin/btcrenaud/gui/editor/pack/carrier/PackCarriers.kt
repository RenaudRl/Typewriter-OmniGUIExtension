package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.pack.PackProviderChoice
import btcrenaud.gui.resourcepack.PluginProbe
import org.bukkit.Bukkit

/**
 * Which pack ships the GUI: the choice of the configuration, settled against the plugins that are enabled.
 *
 * Automatic order: CraftEngine, Nexo, ItemsAdder (the first one present), else Standalone. A forced plugin that
 * is not enabled falls back to the automatic order with a warning, so a typo or a removed plugin never costs the pack.
 */
object PackCarriers {

    /** Names of the pack plugins, as `plugin.yml` declares them, in automatic order. */
    val PLUGIN_NAMES = listOf("CraftEngine", "Nexo", "ItemsAdder")

    private val NAME_OF = mapOf(
        PackProviderChoice.CRAFTENGINE to "CraftEngine",
        PackProviderChoice.NEXO to "Nexo",
        PackProviderChoice.ITEMSADDER to "ItemsAdder",
    )

    /** The event classes each carrier listens to: an older version of the plugin may lack them. */
    private val EVENT_CLASSES = mapOf(
        PackProviderChoice.CRAFTENGINE to listOf(
            "net.momirealms.craftengine.bukkit.api.event.AsyncResourcePackCacheEvent",
            "net.momirealms.craftengine.bukkit.api.event.AsyncResourcePackGenerateEvent",
        ),
        PackProviderChoice.NEXO to listOf(NexoCarrier.PRE_PACK_EVENT),
        PackProviderChoice.ITEMSADDER to listOf(ItemsAdderCarrier.PACK_COMPRESSED_EVENT),
    )

    /** The carrier [choice] resolves to, [PackProviderChoice.STANDALONE] when none: never [PackProviderChoice.AUTO]. */
    fun resolve(
        choice: PackProviderChoice,
        enabled: (String) -> Boolean = PluginProbe::enabled,
        warn: (String) -> Unit,
    ): PackProviderChoice {
        if (choice == PackProviderChoice.STANDALONE) return PackProviderChoice.STANDALONE
        val forced = NAME_OF[choice]
        if (forced != null) {
            if (enabled(forced)) return choice
            warn("[GUI] packProvider is $choice but $forced is not enabled: choosing the provider automatically.")
        }
        return NAME_OF.entries.firstOrNull { enabled(it.value) }?.key ?: PackProviderChoice.STANDALONE
    }

    /**
     * The first event class of [choice] that [loader] cannot find, or null when all are there. Looked up without
     * initializing the class, so that a plugin that lacks one is known before any listener is registered.
     */
    fun missingEventClass(choice: PackProviderChoice, loader: ClassLoader): String? =
        EVENT_CLASSES[choice].orEmpty().firstOrNull { name ->
            try {
                Class.forName(name, false, loader)
                false
            } catch (_: ClassNotFoundException) {
                true
            } catch (_: LinkageError) {
                true
            } catch (_: RuntimeException) {
                true // the closed loader of a plugin disabled meanwhile (see GlyphLoadEvents)
            }
        }

    /**
     * The carrier of [choice], or null for Standalone, or when the plugin lacks an event class the carrier needs
     * ([warn] says which: the Standalone pack is used then). Call it only for a plugin [resolve] found enabled.
     *
     * @param loader the class loader of the plugin of [choice]; by default the one the server holds for it.
     */
    fun create(
        choice: PackProviderChoice,
        warn: (String) -> Unit = {},
        loader: ClassLoader? = NAME_OF[choice]?.let { Bukkit.getPluginManager().getPlugin(it)?.javaClass?.classLoader },
    ): PackCarrier? {
        val plugin = NAME_OF[choice] ?: return null
        val missing = if (loader == null) "a class loader" else missingEventClass(choice, loader)
        if (missing != null) {
            warn("[GUI] $plugin is enabled but lacks $missing (an older version?): the Standalone pack is used.")
            return null
        }
        return when (choice) {
            PackProviderChoice.CRAFTENGINE -> CraftEngineCarrier()
            PackProviderChoice.NEXO -> NexoCarrier()
            else -> ItemsAdderCarrier()
        }
    }
}
