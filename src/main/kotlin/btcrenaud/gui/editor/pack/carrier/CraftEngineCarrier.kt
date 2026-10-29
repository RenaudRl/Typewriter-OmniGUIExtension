package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.pack.PackFingerprint
import com.typewritermc.engine.paper.logger
import net.momirealms.craftengine.bukkit.api.event.AsyncResourcePackCacheEvent
import net.momirealms.craftengine.bukkit.api.event.AsyncResourcePackGenerateEvent
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ships the GUI pack inside the pack of CraftEngine, through its public API.
 *
 * API: CraftEngine 26.9.1, `AsyncResourcePackCacheEvent.registerExternalResourcePack(Path)` (to be called on every
 * firing of the event) and `AsyncResourcePackGenerateEvent.zipFilePath()`; docs https://xiao-momi.github.io/craft-engine-wiki/api
 * and https://repo.momirealms.net/releases/. Before 26.9.1 a zip is refused (a `Path.endsWith` that never matched).
 * CraftEngine's cache skips an external pack whose size and time did not change: the zip is only rewritten when it did.
 */
class CraftEngineCarrier : PackCarrier {

    override val name = "CraftEngine"
    override val rebuildCommand = "craftengine reload pack"

    private var listener: Listener? = null

    override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
        val registered = object : Listener {
            @EventHandler
            fun onCache(event: AsyncResourcePackCacheEvent) {
                if (!Files.isRegularFile(zip)) return
                try {
                    event.registerExternalResourcePack(zip)
                } catch (failure: IllegalArgumentException) {
                    logger.warning("[GUI] CraftEngine refused the GUI pack '$zip' (CraftEngine older than 26.9.1 refuses a zip): $failure")
                }
            }

            @EventHandler
            fun onGenerate(event: AsyncResourcePackGenerateEvent) {
                built = PackFingerprint.readFrom(event.zipFilePath())
                onBuilt()
            }
        }
        listener = registered
        Bukkit.getPluginManager().registerEvents(registered, plugin)
    }

    // Nothing to do: CraftEngine asks for the zip itself, on its next build.
    override fun publish(content: GuiPackContent) = Unit

    override fun builtFingerprint(): String? = built

    override fun close() {
        listener?.let(HandlerList::unregisterAll)
        listener = null
    }

    private companion object {
        /**
         * What CraftEngine's last pack holds. Kept across the reloads of Typewriter (the class stays loaded): the
         * next load would otherwise not know that its content is already in the pack, and ask for a useless rebuild.
         */
        @Volatile
        var built: String? = null
    }
}
