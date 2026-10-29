package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.pack.PackFingerprint
import com.nexomc.nexo.api.events.resourcepack.NexoPrePackGenerateEvent
import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ships the GUI pack inside the pack of Nexo, through its public API.
 *
 * API: Nexo 1.28.0, `NexoPrePackGenerateEvent.addResourcePack(File)`, fired before every build of its pack and
 * answering whether the merge worked; docs https://docs.nexomc.com/community-guides/api.md and
 * https://repo.nexomc.com/releases/. Nexo has no event after the build: a merge that succeeded is the receipt.
 */
class NexoCarrier : PackCarrier {

    override val name = "Nexo"
    override val rebuildCommand = "nexo reload pack"

    private var listener: Listener? = null

    override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
        val registered = object : Listener {
            @EventHandler
            fun onPrePack(event: NexoPrePackGenerateEvent) {
                if (!Files.isRegularFile(zip)) return
                val stamp = PackFingerprint.readFrom(zip)
                if (event.addResourcePack(zip.toFile())) {
                    merged = stamp
                    onBuilt()
                } else {
                    merged = null
                    logger.warning("[GUI] Nexo did not merge the GUI pack '$zip'.")
                }
            }
        }
        listener = registered
        Bukkit.getPluginManager().registerEvents(registered, plugin)
    }

    // Nothing to do: Nexo takes the zip through the event, on its next build.
    override fun publish(content: GuiPackContent) = Unit

    override fun builtFingerprint(): String? = merged

    override fun close() {
        listener?.let(HandlerList::unregisterAll)
        listener = null
    }

    private companion object {
        /** What Nexo merged into its last pack; kept across the reloads of Typewriter, see [CraftEngineCarrier]. */
        @Volatile
        var merged: String? = null
    }
}
