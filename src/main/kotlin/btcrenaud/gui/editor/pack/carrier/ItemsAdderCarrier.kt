package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.pack.PackFingerprint
import btcrenaud.gui.resourcepack.PackPathGuard
import btcrenaud.gui.resourcepack.PluginProbe
import com.typewritermc.engine.paper.logger
import dev.lone.itemsadder.api.Events.ItemsAdderPackCompressedEvent
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ships the GUI pack inside the pack of ItemsAdder. ItemsAdder has no event that takes an external pack, so the
 * content is dropped as files in the folder it reads its resource pack content from, then `iazip` rebuilds.
 *
 * API: ItemsAdder API 4.0.17 (Maven Central `beer.devs:itemsadder-api`, https://github.com/LoneDev6/API-ItemsAdder),
 * `ItemsAdderPackCompressedEvent` (read from the jar: the wiki does not list it; fired once its pack is zipped).
 * Folder `plugins/ItemsAdder/contents/<namespace>/resourcepack/assets/...` and `/iazip`:
 * https://wiki.itemsadder.com/adding-content/merge-resourcepacks. Built pack `plugins/ItemsAdder/output/generated.zip`:
 * only a third-party doc says so (https://docs-a7j.pages.dev/en/iaup/overview/), to confirm on the bench.
 * `pack.mcmeta` and `pack.png` stay out: ItemsAdder owns them.
 *
 * Only the folder [CONTENT_FOLDER] is ever written, and it is cleaned of what the content no longer has.
 */
class ItemsAdderCarrier(
    private val dataFolder: () -> Path? = { PluginProbe.dataFolder(PLUGIN_NAME) },
) : PackCarrier {

    override val name = PLUGIN_NAME
    override val rebuildCommand = "iazip"

    private var listener: Listener? = null

    override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
        val registered = object : Listener {
            @EventHandler
            fun onCompressed(@Suppress("UNUSED_PARAMETER") event: ItemsAdderPackCompressedEvent) = onBuilt()
        }
        listener = registered
        Bukkit.getPluginManager().registerEvents(registered, plugin)
    }

    override fun publish(content: GuiPackContent) {
        val data = dataFolder() ?: return logger.warning("[GUI] ItemsAdder data folder not found: the GUI pack was not handed over.")
        val changed = sync(data.resolve("contents").resolve(CONTENT_FOLDER).resolve("resourcepack"), content.files)
        if (changed) logger.info("[GUI] GUI pack files updated in ItemsAdder's contents/$CONTENT_FOLDER.")
    }

    override fun builtFingerprint(): String? = dataFolder()?.let { PackFingerprint.readFrom(it.resolve("output").resolve("generated.zip")) }

    override fun close() {
        listener?.let(HandlerList::unregisterAll)
        listener = null
    }

    companion object {
        const val PLUGIN_NAME = "ItemsAdder"

        /** The namespace folder OmniGUI owns under `contents/`. */
        const val CONTENT_FOLDER = "omnigui"

        /**
         * Makes `root/assets` hold exactly the `assets/` files of [files] (the stamp included), and writes only
         * what differs, so ItemsAdder's own change detection is not triggered by a rewrite of identical bytes.
         * Returns whether anything changed.
         */
        fun sync(root: Path, files: Map<String, ByteArray>): Boolean {
            val wanted = files.filterKeys { it.startsWith("assets/") }
            var changed = false
            for ((path, bytes) in wanted) {
                val target = PackPathGuard.resolveUnder(root, path) ?: continue
                if (Files.isRegularFile(target) && Files.readAllBytes(target).contentEquals(bytes)) continue
                Files.createDirectories(target.parent)
                Files.write(target, bytes)
                changed = true
            }
            val assets = root.resolve("assets")
            if (Files.isDirectory(assets)) {
                val stale = Files.walk(assets).use { stream ->
                    stream.filter { Files.isRegularFile(it) && root.relativize(it).toString().replace('\\', '/') !in wanted }.toList()
                }
                stale.forEach { Files.delete(it); changed = true }
            }
            return changed
        }
    }
}
