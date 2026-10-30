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
import java.lang.reflect.Method
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ships the GUI pack inside the pack of Nexo, through its public API.
 *
 * API: Nexo 1.29.1 (javap on nexo-1.29.1.jar), `NexoPrePackGenerateEvent.addResourcePack(File)` (public final,
 * answers a boolean; the `ResourcePack` overload is a different signature), fired before every build of its pack; a
 * Bukkit event with the static `getHandlerList()`. Artifact https://repo.nexomc.com/releases/ (`com.nexomc:nexo`), docs
 * https://docs.nexomc.com/community-guides/api.md. Nexo also fires `NexoPostPackGenerateEvent` and
 * `NexoPackFinishedEvent` after a build, but a merge that succeeded is the receipt used here: the zip is in the build.
 *
 * Nexo is reached by reflection, with no compile-time dependency: its jar carries Kotlin 2.4 metadata that this
 * build's compiler (2.2) refuses, and the flag that lifts the check would then apply to the whole extension.
 */
class NexoCarrier : PackCarrier {

    override val name = "Nexo"
    override val rebuildCommand = "nexo reload pack"

    private var listener: Listener? = null

    override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
        // a ReflectiveOperationException, like the other ways Nexo can lack the API: the caller falls back to the Standalone pack
        val loader = Bukkit.getPluginManager().getPlugin(name)?.javaClass?.classLoader ?: throw ClassNotFoundException("Nexo is not enabled")
        val eventClass = Class.forName(PRE_PACK_EVENT, false, loader).asSubclass(Event::class.java)
        val addResourcePack = eventClass.getMethod("addResourcePack", File::class.java)
        val registered = object : Listener {}
        val executor = EventExecutor { _, event ->
            if (eventClass.isInstance(event)) mergeInto(event, addResourcePack, zip, onBuilt)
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

        /**
         * Hands [zip] to the `NexoPrePackGenerateEvent` [event] through [addResourcePack] and keeps the receipt. Never
         * throws: a zip Nexo cannot read costs the GUI pack in this build, with a line that says why, and not the build.
         */
        internal fun mergeInto(event: Any, addResourcePack: Method, zip: Path, onBuilt: () -> Unit) {
            if (!Files.isRegularFile(zip)) return
            val stamp = PackFingerprint.readFrom(zip)
            // null: the call itself failed and said why; false: Nexo answered that it did not merge
            val merge: Boolean? = try {
                addResourcePack.invoke(event, zip.toFile()) as? Boolean
            } catch (failure: ReflectiveOperationException) {
                logger.warning("[GUI] Nexo failed to merge the GUI pack '$zip': ${failure.cause ?: failure}")
                null
            } catch (failure: LinkageError) {
                logger.warning("[GUI] Nexo failed to merge the GUI pack '$zip' (its API is not the expected one): $failure")
                null
            }
            if (merge == true) {
                merged = stamp
                onBuilt()
            } else {
                merged = null
                if (merge == false) logger.warning("[GUI] Nexo did not merge the GUI pack '$zip'.")
            }
        }
    }
}
