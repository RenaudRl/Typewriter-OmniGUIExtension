package btcrenaud.gui

import com.typewritermc.core.books.pages.Colors
import com.typewritermc.core.extension.annotations.Entry
import com.typewritermc.core.extension.annotations.Help
import com.typewritermc.engine.paper.entry.ManifestEntry

/**
 * Global configuration entry for the GUI extension.
 * Set [debug] to true to enable verbose logging for scroll, command, and animation events.
 */
@Entry("gui_config", "GUI Extension Configuration", Colors.BLUE, "mdi:cog")
class GuiConfigEntry(
    override val id: String = "default",
    @Help("Enable debug logging for GUI internal commands, scroll events, and animations.")
    val debug: Boolean = false,
    @Help("Hide vanilla tooltip lines (attack damage, armour, durability, enchantment lists…) on menu buttons.\nSlots the player can take from are never touched.")
    val hideVanillaItemStats: Boolean = true,
    @Help(
        "Font keys (namespace:path, e.g. minecraft:default) of the text alphabets a menu text layer can be written in, " +
            "at any height of a title (<gui_line>). A font must define the letter A to count as an alphabet.\n" +
            "The first one is the default alphabet. minecraft:default (the Vanilla client font) is always available; " +
            "any other font is read from the CraftEngine resource packs."
    )
    val textAlphabets: List<String> = DEFAULT_TEXT_ALPHABETS,
) : ManifestEntry {
    override val name: String get() = "gui_config"
}

/** The Vanilla client font: the one alphabet every server has without any resource pack. */
val DEFAULT_TEXT_ALPHABETS: List<String> = listOf("minecraft:default")
