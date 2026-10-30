package btcrenaud.gui.resourcepack.reader

import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.file.Path

/**
 * What the editor needs from a pack plugin (CraftEngine, Nexo, ItemsAdder) to show a custom item flat: whether the
 * plugin knows an id, and where its pack files are. The plugin is reached by reflection, through the class loader the
 * server holds for it, and only ever by the readers' `create`, which answers null ("no reader") when the plugin, a class
 * or a method is missing: a plugin update that renames something costs the icons, never an exception.
 *
 * Two phases, because they have different thread rules: [describe] calls the plugin's API and must run on the global
 * region scheduler (see `GlobalThread`); [files] only builds file sources, and reading them blocks on the disk.
 */
internal interface PackReader {
    /** The plugin's name, as `plugin.yml` declares it. */
    val pluginName: String

    /** What the plugin says about [id]; null when it does not know the item. Plugin API: global thread only. */
    fun describe(id: PackItemId): PackItemHint?

    /** The pack files of the plugin, as they are now (a rebuilt pack is seen at the next call). */
    fun files(): PackFiles
}

/** A pack plugin that is enabled: the loader of its classes and its data folder, both resolved at the start of the host. */
internal class PackPlugin(val loader: ClassLoader, val dataFolder: Path)

internal object PackReaders {

    /** The readers of the plugins [find] returns, in the order of the automatic pack choice (CraftEngine, Nexo, ItemsAdder). */
    fun discover(find: (String) -> PackPlugin?): List<PackReader> = listOfNotNull(
        find(CraftEnginePackReader.PLUGIN)?.let { CraftEnginePackReader.create(it.loader, it.dataFolder) },
        find(NexoPackReader.PLUGIN)?.let { NexoPackReader.create(it.loader, it.dataFolder) },
        find(ItemsAdderPackReader.PLUGIN)?.let { ItemsAdderPackReader.create(it.loader, it.dataFolder) },
    )

    /** [method] of [className] as [loader] sees it, or null when the class, the method or its linkage is missing. */
    fun method(loader: ClassLoader, className: String, method: String, vararg parameters: Class<*>, static: Boolean): Method? =
        try {
            Class.forName(className, false, loader).getMethod(method, *parameters)
                .takeIf { Modifier.isStatic(it.modifiers) == static }
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: LinkageError) {
            null
        } catch (_: RuntimeException) {
            null // the closed loader of a plugin disabled meanwhile, or a refused reflective access
        }
}
