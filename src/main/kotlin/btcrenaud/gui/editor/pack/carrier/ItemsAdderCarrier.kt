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
 * Ships the GUI pack inside the pack of ItemsAdder, by one of two ways according to the version.
 *
 * ItemsAdder 5.x: the handler of `ItemsAdderPackCompressedEvent` sets the `assets/` files of the GUI zip as entries of
 * the pack being built ([ItemsAdderEntryApi], found by reflection with the loader of the plugin; javap source there).
 * The event is fired while the pack is collected, before it is zipped, so the build that fires it already holds the
 * content. Nothing is dropped in ItemsAdder's folders, and the files an earlier load of this carrier dropped there are
 * taken out by [release]. The receipt is what the handler injected (as [NexoCarrier] does), kept across reloads of
 * Typewriter since ItemsAdder does not build again for them. `iazip` is still the [rebuildCommand]: the event only
 * fires during a build, so content published after the last build needs one to enter the pack (that `iazip` reaches
 * the code that fires the event is read from the bytecode, not run).
 *
 * ItemsAdder 4.x (the event has no `setEntry`): the content is dropped as files in the folder ItemsAdder reads its
 * resource pack content from, then `iazip` rebuilds, and the receipt is read from the pack it built.
 *
 * API of 4.x: ItemsAdder API 4.0.17 (Maven Central `beer.devs:itemsadder-api`, https://github.com/LoneDev6/API-ItemsAdder),
 * `ItemsAdderPackCompressedEvent` (read from the jar: the wiki does not list it).
 * Folder `plugins/ItemsAdder/contents/<namespace>/resourcepack/assets/...` and `/iazip`:
 * https://wiki.itemsadder.com/adding-content/merge-resourcepacks. Built pack `plugins/ItemsAdder/output/generated.zip`:
 * only a third-party doc says so (https://docs-a7j.pages.dev/en/iaup/overview/), and a constant `/output/generated.zip`
 * was seen in the obfuscated class `itemsadder/m/d` of 5.0.0-beta-2; NOT confirmed, to confirm on the bench.
 * `pack.mcmeta` and `pack.png` stay out: ItemsAdder owns them.
 *
 * Only the folder [CONTENT_FOLDER] is ever written, and only the files a manifest says OmniGUI wrote are replaced
 * or deleted (see [sync]).
 */
class ItemsAdderCarrier internal constructor(
    private val dataFolder: () -> Path?,
    private val warn: (String) -> Unit,
    private val entryApi: () -> ItemsAdderEntryApi?,
) : PackCarrier {

    @JvmOverloads // keeps the no-argument constructor of the previous API
    constructor(
        dataFolder: () -> Path? = { PluginProbe.dataFolder(PLUGIN_NAME) },
        warn: (String) -> Unit = { logger.warning(it) },
    ) : this(
        dataFolder, warn,
        { ItemsAdderEntryApi.probe(Bukkit.getPluginManager().getPlugin(PLUGIN_NAME)?.javaClass?.classLoader) },
    )

    override val name = PLUGIN_NAME
    override val rebuildCommand = "iazip"

    private var listener: Listener? = null

    /** Null on ItemsAdder 4.x: the files are dropped in its folder instead. Probed once, at first use. */
    private val api: ItemsAdderEntryApi? by lazy(entryApi)

    /** A load publishes at each build: a problem with one path is said once, not at every reload of the page. */
    private val warned = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun warnOnce(message: String) {
        if (warned.add(message)) warn(message)
    }

    override fun open(plugin: Plugin, zip: Path, onBuilt: () -> Unit) {
        val registered = object : Listener {
            @EventHandler
            fun onCompressed(event: ItemsAdderPackCompressedEvent) {
                api?.let { inject(it, event, zip) }
                onBuilt()
            }
        }
        listener = registered
        Bukkit.getPluginManager().registerEvents(registered, plugin)
    }

    /** Runs on the asynchronous build thread of ItemsAdder. [injected] is null when nothing (or not all) went in. */
    private fun inject(entries: ItemsAdderEntryApi, event: Any, zip: Path) {
        injected = when {
            !Files.isRegularFile(zip) -> null // no GUI pack written yet: this build goes without it
            else -> try {
                entries.inject(event, zip, ::warnOnce)
            } catch (failure: Exception) { // a handler that throws would keep onBuilt from being called; the cause is in the message
                warnOnce("[GUI] ItemsAdder's pack event did not take the GUI pack ($failure): the pack is built without it.")
                null
            }
        }
    }

    override fun publish(content: GuiPackContent) {
        val data = dataFolder()
        if (api != null) {
            // The zip goes in through the event; what an earlier load dropped as files must not ship twice.
            if (data != null) releaseDroppedFiles(data)
            return
        }
        data ?: return warn("[GUI] ItemsAdder data folder not found: the GUI pack was not handed over.")
        val changed = sync(contentRoot(data), content.files) { warnOnce(it) }
        if (changed) logger.info("[GUI] GUI pack files updated in ItemsAdder's contents/$CONTENT_FOLDER.")
    }

    private fun releaseDroppedFiles(data: Path) {
        try {
            if (release(contentRoot(data), warn)) {
                logger.info("[GUI] The GUI files an earlier load dropped in ItemsAdder's contents/$CONTENT_FOLDER were taken out: its pack event carries the GUI pack now.")
            }
        } catch (failure: java.io.IOException) {
            warn("[GUI] The GUI files could not be taken out of ItemsAdder's folder: $failure")
        }
    }

    override fun builtFingerprint(): String? =
        if (api != null) injected else dataFolder()?.let { PackFingerprint.readFrom(it.resolve("output").resolve("generated.zip")) }

    override fun close() {
        listener?.let(HandlerList::unregisterAll)
        listener = null
    }

    companion object {
        const val PLUGIN_NAME = "ItemsAdder"

        /** The event ItemsAdder fires while it builds its pack: its handlers may set entries on 5.x. */
        const val PACK_COMPRESSED_EVENT = "dev.lone.itemsadder.api.Events.ItemsAdderPackCompressedEvent"

        /** The stamp of what the handler last injected into a pack of ItemsAdder 5.x; kept across the reloads of Typewriter, see [NexoCarrier]. */
        @Volatile
        private var injected: String? = null

        /** The namespace folder OmniGUI owns under `contents/`. */
        const val CONTENT_FOLDER = "omnigui"

        /** Lists, one relative path per line, the files OmniGUI wrote under the root: only those are ever replaced or deleted. */
        const val MANIFEST = ".omnigui-owned"

        /** The folder OmniGUI drops its files in, under the data folder of ItemsAdder. */
        fun contentRoot(itemsAdderData: Path): Path = itemsAdderData.resolve("contents").resolve(CONTENT_FOLDER).resolve("resourcepack")

        /**
         * Takes the files OmniGUI dropped out of [root], for a load where another pack ships the GUI: only the ones the
         * manifest lists, through the same link guard as [sync], then the manifest and the folders left empty. A file that
         * is not in the manifest stays. Returns whether a file was deleted.
         */
        fun release(root: Path, warn: (String) -> Unit = { logger.warning(it) }): Boolean {
            val manifest = root.resolve(MANIFEST)
            if (Files.isSymbolicLink(root) || !Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) return false
            var deleted = 0
            for (path in Files.readAllLines(manifest, StandardCharsets.UTF_8).filter { it.isNotBlank() }) {
                val target = PackPathGuard.resolveUnder(root, path) ?: continue
                if (!reachesNoLink(root, target)) {
                    warn("[GUI] $path leads through a symbolic link: not deleted.")
                    continue
                }
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) continue
                Files.delete(target)
                deleted++
                pruneEmpty(root, target.parent)
            }
            Files.delete(manifest)
            return deleted > 0
        }

        /** Deletes [folder], then its parents, while they are empty and below [root]. */
        private fun pruneEmpty(root: Path, folder: Path?) {
            val base = root.toAbsolutePath().normalize()
            var current = folder
            while (current != null && current != base && current.startsWith(base)) {
                try {
                    Files.delete(current)
                } catch (_: java.nio.file.DirectoryNotEmptyException) {
                    return
                }
                current = current.parent
            }
        }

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
                val target = PackPathGuard.resolveUnder(root, path)
                if (target == null) {
                    // The guard refuses a ':' or a backslash too: such an asset would never reach ItemsAdder's folder.
                    warn("[GUI] '$path' is not a path that can be dropped in ItemsAdder's folder (it leaves it, or holds ':', a backslash or a null character): not written.")
                    continue
                }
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
