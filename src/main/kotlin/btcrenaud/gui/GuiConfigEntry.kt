package btcrenaud.gui

import btcrenaud.gui.editor.pack.PackProviderChoice
import com.typewritermc.core.books.pages.Colors
import com.typewritermc.core.extension.annotations.Entry
import com.typewritermc.core.extension.annotations.Colored
import com.typewritermc.core.extension.annotations.Default
import com.typewritermc.core.extension.annotations.Help
import com.typewritermc.core.extension.annotations.Max
import com.typewritermc.core.extension.annotations.Min
import com.typewritermc.core.extension.annotations.MultiLine
import com.typewritermc.core.extension.annotations.Placeholder
import com.typewritermc.engine.paper.entry.ManifestEntry
import com.typewritermc.engine.paper.entry.entries.ConstVar
import com.typewritermc.engine.paper.entry.entries.Var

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
            "It must be a folder inside gui/ and must not contain the output file. Anything else is refused and the default is used."
    )
    val packAssetsFolder: String = "gui/assets",
    @Default("\"gui/packs/gui-pack.zip\"")
    @Help(
        "File, relative to the Typewriter data folder, where the resource pack is written at every load and reload " +
            "(rewritten only when its content changes). It must end with .zip, sit inside gui/ and outside the assets folder. " +
            "Anything else is refused and the default is used."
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
    @Help(
        "IP address (not a host name) the pack server listens on. The server is small and limits what a client may " +
            "hold open, but it is no replacement for a web server: for a public server put a reverse proxy (nginx, Caddy) " +
            "in front of it, set this to 127.0.0.1 and point the public address at the proxy, and let the proxy " +
            "cap what one client may open (nginx: limit_conn and limit_req on /pack.zip). " +
            "0.0.0.0 accepts every network interface and exposes the port directly."
    )
    val packHostingBindAddress: String = "0.0.0.0",
    @Min(1)
    @Max(65535)
    @Default("8083")
    @Help("TCP port of the pack server. It must be reachable by the players, so open it in the firewall.")
    val packHostingPort: Int = 8083,
    @Default("\"\"")
    @Help(
        "Address players download the pack from, as they reach it from outside, for example http://play.example.com:8083 " +
            "(an http or https address, optionally with a path prefix; /pack.zip is added; no user:password, no ?query, no #fragment). " +
            "Empty: the pack is hosted but never sent to players."
    )
    val packPublicUrl: String = "",
    @Default("true")
    @Help(
        "Send the hosted pack to every player who joins, and to the players online when the pack changes. Needs the pack server and a public address. " +
            "Turn it off to choose when the pack is sent with a send_gui_pack action instead."
    )
    val packSendOnJoin: Boolean = true,
    @Help("Message shown with the download prompt, in MiniMessage, resolved for each player (PlaceholderAPI and variables work). Empty: no message.")
    @Placeholder @Colored @MultiLine
    val packPrompt: Var<String> = ConstVar(""),
    @Default("false")
    @Help("Require the pack: a player who declines it is kicked by the client.")
    val packRequired: Boolean = false,
    @Min(1)
    @Max(1024)
    @Default("64")
    @Help(
        "Most connections the pack server serves at the same time. A connection above it is answered 503 and closed. " +
            "Each one uses a thread and a file descriptor of the server process."
    )
    val packHostingMaxConnections: Int = 64,
    @Min(1)
    @Max(1024)
    @Default("8")
    @Help(
        "Most simultaneous connections from one IP address (an IPv6 /64 network counts as one address). Behind a reverse proxy on this machine every player comes from " +
            "the proxy's address: set it to the same value as the maximum connections."
    )
    val packHostingMaxConnectionsPerIp: Int = 8,
    @Min(5)
    @Max(3600)
    @Default("120")
    @Help(
        "Seconds a download may last, from the connection to the last byte; a slower client is cut off. " +
            "Raise it when the pack is large and players are slow. The request itself (the headers) must arrive in 10 seconds."
    )
    val packHostingExchangeTimeoutSeconds: Int = 120,
    @Default("\"AUTO\"")
    @Help(
        "Who ships the GUI resource pack. AUTO: the first of CraftEngine, Nexo and ItemsAdder that is installed, otherwise OmniGUI " +
            "itself (STANDALONE). Naming a plugin forces it; if it is not installed, AUTO applies. When a pack plugin ships the pack, " +
            "its pack receives the GUI content and the hosting and sending above are turned off. Applied at load and reload, and when " +
            "one of those plugins is enabled later."
    )
    val packProvider: PackProviderChoice = PackProviderChoice.AUTO,
    @Default("true")
    @Help(
        "When the pack of the pack plugin does not hold the current GUI content, run the plugin's own rebuild command once " +
            "(craftengine reload pack, nexo reload pack, iazip), grouped. A rebuild sends the pack again to every player online; " +
            "turn this off to only have the console say which command to run, and run it yourself."
    )
    val packRebuildAutomatically: Boolean = true,
    @Help(
        "Default colour, shadow and readability check of button texts: the colour used when a text layer or a " +
            "slot item name sets none, the minimum contrast against the texture under a text layer, and overrides per button type."
    )
    val buttonText: ButtonTextStyle = ButtonTextStyle(),
) : ManifestEntry {
    // Binary compatibility: extensions compiled before `buttonText` existed call the 21 parameter constructor and its
    // synthetic `$default` twin. Keeping this one (the compiler emits both from it) lets them keep linking; the JVM
    // descriptors are unchanged, only the flag becomes synthetic, which is how a hidden declaration is compiled.
    // Not for new code: the primary constructor is the one to call.
    @Deprecated("Use the primary constructor.", level = DeprecationLevel.HIDDEN)
    constructor(
        id: String = "default",
        debug: Boolean = false,
        hideVanillaItemStats: Boolean = true,
        textAlphabets: List<String> = DEFAULT_TEXT_ALPHABETS,
        viewportMaxFrames: Int = 128,
        viewportMaxPixelsTotal: Int = 4194304,
        packAssetsFolder: String = "gui/assets",
        packOutputFile: String = "gui/packs/gui-pack.zip",
        packDescription: String = "OmniGUI resource pack",
        packHostingEnabled: Boolean = false,
        packHostingBindAddress: String = "0.0.0.0",
        packHostingPort: Int = 8083,
        packPublicUrl: String = "",
        packSendOnJoin: Boolean = true,
        packPrompt: Var<String> = ConstVar(""),
        packRequired: Boolean = false,
        packHostingMaxConnections: Int = 64,
        packHostingMaxConnectionsPerIp: Int = 8,
        packHostingExchangeTimeoutSeconds: Int = 120,
        packProvider: PackProviderChoice = PackProviderChoice.AUTO,
        packRebuildAutomatically: Boolean = true,
    ) : this(
        id, debug, hideVanillaItemStats, textAlphabets, viewportMaxFrames, viewportMaxPixelsTotal, packAssetsFolder,
        packOutputFile, packDescription, packHostingEnabled, packHostingBindAddress, packHostingPort, packPublicUrl,
        packSendOnJoin, packPrompt, packRequired, packHostingMaxConnections, packHostingMaxConnectionsPerIp,
        packHostingExchangeTimeoutSeconds, packProvider, packRebuildAutomatically, ButtonTextStyle(),
    )
    override val name: String get() = "gui_config"
}

/** The Vanilla client font: the one alphabet every server has without any resource pack. */
val DEFAULT_TEXT_ALPHABETS: List<String> = listOf("minecraft:default")
