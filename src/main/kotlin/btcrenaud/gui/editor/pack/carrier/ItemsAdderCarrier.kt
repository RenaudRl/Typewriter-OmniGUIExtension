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
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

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
 * Only the folder [CONTENT_FOLDER] is ever written, and only the files a manifest says OmniGUI wrote are replaced
 * or deleted (see [sync]).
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

        /** Lists, one relative path per line, the files OmniGUI wrote under the root: only those are ever replaced or deleted. */
        const val MANIFEST = ".omnigui-owned"

        /**
         * Makes the `assets/` files of [files] (the stamp included) present under [root], writing only what differs
         * so ItemsAdder's change detection is not triggered by identical bytes. Returns whether anything changed.
         *
         * A file is OmniGUI's only if the manifest of the previous run lists it: a file that is not listed is never
         * overwritten (skipped, [warn]) and never deleted, and a folder that holds files but no manifest is refused
         * rather than adopted. Nothing is written or deleted through a symbolic link. The manifest is written first
         * with everything that may exist after the run, then again with what does, each time beside then moved.
         * shortcut: a link swapped in between the check and the write is not caught, close it with an openat-style API if needed.
         */
        fun sync(root: Path, files: Map<String, ByteArray>, warn: (String) -> Unit = { logger.warning(it) }): Boolean {
            if (Files.isSymbolicLink(root)) return false.also { warn("[GUI] $root is a symbolic link: the GUI pack is not written there.") }
            val manifest = root.resolve(MANIFEST)
            val previous: Set<String> = if (Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
                Files.readAllLines(manifest, StandardCharsets.UTF_8).filter { it.isNotBlank() }.toSet()
            } else {
                if (Files.isDirectory(root) && Files.list(root).use { it.findAny().isPresent }) {
                    return false.also { warn("[GUI] $root holds files that OmniGUI did not write (no $MANIFEST): the GUI pack is not written there.") }
                }
                emptySet()
            }

            val wanted = files.filterKeys { it.startsWith("assets/") }
            val owned = LinkedHashSet<String>()
            val writes = ArrayList<Pair<Path, ByteArray>>()
            for ((path, bytes) in wanted) {
                val target = PackPathGuard.resolveUnder(root, path) ?: continue
                if (!reachesNoLink(root, target)) {
                    warn("[GUI] $path leads through a symbolic link: not written.")
                    continue
                }
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    if (path !in previous) {
                        warn("[GUI] $target exists and OmniGUI did not write it: kept, the GUI file '$path' is not written.")
                        continue
                    }
                    owned += path
                    if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.readAllBytes(target).contentEquals(bytes)) continue
                } else {
                    owned += path
                }
                writes += target to bytes
            }
            val stale = previous.filter { it !in wanted }

            writeManifest(root, manifest, owned + stale)
            for ((target, bytes) in writes) {
                Files.createDirectories(target.parent)
                Files.write(target, bytes)
            }
            var deleted = 0
            for (path in stale) {
                val target = PackPathGuard.resolveUnder(root, path) ?: continue
                if (reachesNoLink(root, target) && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    Files.delete(target)
                    deleted++
                }
            }
            writeManifest(root, manifest, owned)
            return writes.isNotEmpty() || deleted > 0
        }

        /** True when no component from [root] down to [target] is a symbolic link, and what exists of it really stays under [root]. */
        private fun reachesNoLink(root: Path, target: Path): Boolean {
            val base = root.toAbsolutePath().normalize()
            var current: Path = target
            while (current != base) {
                if (Files.isSymbolicLink(current)) return false
                current = current.parent ?: return false
            }
            if (!Files.exists(base)) return true
            // A junction is not a symbolic link on Windows: the real path of the nearest existing part still tells.
            val existing = generateSequence(target) { it.parent }.first { Files.exists(it) }
            return PackPathGuard.staysUnder(base, existing)
        }

        private fun writeManifest(root: Path, manifest: Path, paths: Collection<String>) {
            Files.createDirectories(root)
            val partial = manifest.resolveSibling("$MANIFEST.tmp")
            try {
                Files.writeString(partial, paths.joinToString("\n"), StandardCharsets.UTF_8)
                Files.move(partial, manifest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(partial)
            }
        }
    }
}
