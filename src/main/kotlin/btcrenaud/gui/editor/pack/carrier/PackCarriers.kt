package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.pack.PackProviderChoice
import btcrenaud.gui.resourcepack.PluginProbe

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
     * The carrier of [choice], or null for Standalone. The classes of the plugin load here, so call it only for a
     * plugin [resolve] found enabled.
     */
    fun create(choice: PackProviderChoice): PackCarrier? = when (choice) {
        PackProviderChoice.CRAFTENGINE -> CraftEngineCarrier()
        PackProviderChoice.NEXO -> NexoCarrier()
        PackProviderChoice.ITEMSADDER -> ItemsAdderCarrier()
        PackProviderChoice.STANDALONE, PackProviderChoice.AUTO -> null
    }
}
