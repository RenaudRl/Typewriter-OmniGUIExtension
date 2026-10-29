package btcrenaud.gui

import btcrenaud.gui.editor.pack.PackProviderChoice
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
    @Default("\"gui/assets\"")
    @Help(
        "Folder, relative to the Typewriter data folder, that holds what the resource pack is built from: generated/ and custom/ " +
            "(textures), font/ (hand-made font providers) and an optional pack.png. Created on first load. " +
            "A path that leaves the data folder is refused and the default is used."
    )
    val packAssetsFolder: String = "gui/assets",
    @Default("\"gui/packs/gui-pack.zip\"")
    @Help(
        "File, relative to the Typewriter data folder, where the resource pack is written at every load and reload " +
            "(rewritten only when its content changes). A path that leaves the data folder is refused and the default is used."
    )
    val packOutputFile: String = "gui/packs/gui-pack.zip",
    @Default("\"OmniGUI resource pack\"")
    @Help("Description of the generated resource pack, shown in the client's resource pack list.")
    val packDescription: String = "OmniGUI resource pack",
    @Default("false")
    @Help(
        "Serve the generated resource pack over HTTP (/pack.zip and /pack.sha1) from this server, so players can download it. " +
            "Off by default: it opens a port. Turn it on only when no resource pack plugin (CraftEngine, Nexo, ItemsAdder) " +
            "ships the GUI pack for you. Applied at load and reload."
    )
    val packHostingEnabled: Boolean = false,
    @Default("\"0.0.0.0\"")
    @Help("Address the pack server listens on. 0.0.0.0 accepts every network interface; 127.0.0.1 only the local machine (behind a reverse proxy).")
    val packHostingBindAddress: String = "0.0.0.0",
    @Min(1)
    @Max(65535)
    @Default("8083")
    @Help("TCP port of the pack server. It must be reachable by the players, so open it in the firewall.")
    val packHostingPort: Int = 8083,
    @Default("\"\"")
    @Help(
        "Address players download the pack from, as they reach it from outside, for example http://play.example.com:8083 " +
            "(no path: /pack.zip is added). Empty: the pack is hosted but never sent to players."
    )
    val packPublicUrl: String = "",
    @Default("true")
    @Help("Send the hosted pack to every player who joins, and to the players online when the pack changes. Needs the pack server and a public address.")
    val packSendOnJoin: Boolean = true,
    @Default("\"\"")
    @Help("Message shown with the download prompt, in MiniMessage. Empty: no message.")
    val packPrompt: String = "",
    @Default("false")
    @Help("Require the pack: a player who declines it is kicked by the client.")
    val packRequired: Boolean = false,
    @Default("\"AUTO\"")
    @Help(
        "Who ships the GUI resource pack. AUTO: the first of CraftEngine, Nexo and ItemsAdder that is installed, otherwise OmniGUI " +
            "itself (STANDALONE). Naming a plugin forces it; if it is not installed, AUTO applies. When a pack plugin ships the pack, " +
            "its pack receives the GUI content and the hosting and sending above are turned off. Applied at load and reload, and when " +
            "one of those plugins is enabled later."
    )
    val packProvider: PackProviderChoice = PackProviderChoice.AUTO,
    @Default("false")
    @Help(
        "When the pack of the pack plugin does not hold the current GUI content, run the plugin's own rebuild command once " +
            "(craftengine reload pack, nexo reload pack, iazip), grouped. A rebuild sends the pack again to every player online, " +
            "so it is off by default: the console then only says which command to run, and you run it yourself."
    )
    val packRebuildAutomatically: Boolean = false,
) : ManifestEntry {
    override val name: String get() = "gui_config"
}

/** The Vanilla client font: the one alphabet every server has without any resource pack. */
val DEFAULT_TEXT_ALPHABETS: List<String> = listOf("minecraft:default")
