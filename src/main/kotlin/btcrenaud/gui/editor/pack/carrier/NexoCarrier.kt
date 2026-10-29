package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.pack.PackFingerprint
import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.event.Event
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ships the GUI pack inside the pack of Nexo, through its public API.
 *
 * API: Nexo 1.28.0, `NexoPrePackGenerateEvent.addResourcePack(File)`, fired before every build of its pack and
 * answering whether the merge worked; docs https://docs.nexomc.com/community-guides/api.md and
 * https://repo.nexomc.com/releases/. Nexo has no event after the build: a merge that succeeded is the receipt.
 *
 * Nexo is reached by reflection, with no compile-time dependency: its jar carries Kotlin 2.4 metadata that this
 * build's compiler (2.2) refuses, and the flag that lifts the check would then apply to the whole extension.
 */
class NexoCarrier : PackCarrier {

    override val name = "Nexo"
    override val rebuildCommand = "nexo reload pack"

    private var listener: Listener? = null

    override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
        val loader = Bukkit.getPluginManager().getPlugin(name)?.javaClass?.classLoader ?: error("Nexo is not enabled")
        val eventClass = Class.forName(PRE_PACK_EVENT, false, loader).asSubclass(Event::class.java)
        val addResourcePack = eventClass.getMethod("addResourcePack", File::class.java)
        val registered = object : Listener {}
        val executor = EventExecutor { _, event ->
            if (!eventClass.isInstance(event) || !Files.isRegularFile(zip)) return@EventExecutor
            val stamp = PackFingerprint.readFrom(zip)
            if (addResourcePack.invoke(event, zip.toFile()) as Boolean) {
                merged = stamp
                onBuilt()
            } else {
                merged = null
                logger.warning("[GUI] Nexo did not merge the GUI pack '$zip'.")
            }
        }
        Bukkit.getPluginManager().registerEvent(eventClass, registered, EventPriority.NORMAL, executor, plugin)
        listener = registered
    }

    // Nothing to do: Nexo takes the zip through the event, on its next build.
    override fun publish(content: GuiPackContent) = Unit

    override fun builtFingerprint(): String? = merged

    override fun close() {
        listener?.let(HandlerList::unregisterAll)
        listener = null
    }

    companion object {
        const val PRE_PACK_EVENT = "com.nexomc.nexo.api.events.resourcepack.NexoPrePackGenerateEvent"

        /** What Nexo merged into its last pack; kept across the reloads of Typewriter, see [CraftEngineCarrier]. */
        @Volatile
        private var merged: String? = null
    }
}
