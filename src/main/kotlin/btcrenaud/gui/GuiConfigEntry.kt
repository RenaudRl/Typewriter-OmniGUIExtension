package btcrenaud.gui

import com.typewritermc.core.books.pages.Colors
import com.typewritermc.core.extension.annotations.Entry
import com.typewritermc.core.extension.annotations.Default
import com.typewritermc.core.extension.annotations.Help
import com.typewritermc.core.extension.annotations.Max
import com.typewritermc.core.extension.annotations.Min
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
    @Min(1)
    @Max(128)
    @Default("128")
    @Help(
        "Most scroll positions (frames) one scrolling viewport of a menu page may have; a viewport above it is refused " +
            "when the page is published. Each frame is a glyph of the pack: lower it to keep the resource pack light."
    )
    val viewportMaxFrames: Int = 128,
    @Min(1)
    @Max(67108864)
    @Default("4194304")
    @Help(
        "Most frame pixels (width x height x frames, summed over all the scrolling viewports) the generated resource pack " +
            "may hold; about 4 bytes of client memory per pixel. 4194304 is roughly 16 MB."
    )
    val viewportMaxPixelsTotal: Int = 4194304,
) : ManifestEntry {
    override val name: String get() = "gui_config"
}

/** The Vanilla client font: the one alphabet every server has without any resource pack. */
val DEFAULT_TEXT_ALPHABETS: List<String> = listOf("minecraft:default")
