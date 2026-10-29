package btcrenaud.gui.editor.pack

/**
 * Who ships the GUI resource pack to the players: a resource pack plugin that is installed, or OmniGUI
 * itself ([STANDALONE]). The value of `GuiConfigEntry.packProvider`.
 *
 * A pack plugin that ships the pack receives the GUI content in its own pack; OmniGUI then neither hosts
 * nor sends anything.
 */
enum class PackProviderChoice {
    /** The first installed plugin, in the order CraftEngine, Nexo, ItemsAdder; none installed: [STANDALONE]. */
    AUTO,

    /** OmniGUI builds, hosts and sends its own pack, whatever else is installed. */
    STANDALONE,

    CRAFTENGINE,

    NEXO,

    ITEMSADDER,
}
