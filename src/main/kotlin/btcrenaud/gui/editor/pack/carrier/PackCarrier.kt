package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.assets.GuiPackContent
import org.bukkit.plugin.Plugin
import java.nio.file.Path

/**
 * A resource pack plugin that ships the GUI pack in its own pack, in place of the Standalone hosting.
 *
 * A carrier never changes the plugin: it hands the [GuiPackContent] over through the plugin's public API (an
 * event it fires while it builds its pack) or, when it has none, through the folder the plugin reads its content
 * from. The plugin then merges it and distributes the result, so OmniGUI neither hosts nor sends anything.
 *
 * The implementations touch the classes of their plugin: build them only once [PackCarriers] found the plugin
 * enabled, and never call a carrier from a game thread (it reads and writes the disk).
 */
interface PackCarrier {

    /** Plugin name, as it appears in the logs. */
    val name: String

    /** Console command that makes the plugin build its pack again, merging what [publish] handed over. */
    val rebuildCommand: String

    /**
     * Starts listening to the plugin. [zip] is where the GUI content is written as a zip (the plugins that merge a
     * zip read it from there, so the one of the previous run is merged when the plugin builds before this load
     * published). [onBuilt] is called, from whatever thread the plugin builds on, each time it finished a pack:
     * read [builtFingerprint] then.
     */
    fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit)

    /** Hands [content] over: [zip] is already written. Reads and writes the disk. */
    fun publish(content: GuiPackContent)

    /**
     * The [btcrenaud.gui.editor.pack.PackFingerprint] of the GUI content inside the last pack the plugin built, or
     * null when it has built none since this load, or built it without our content.
     */
    fun builtFingerprint(): String?

    /** Stops listening. */
    fun close()
}
