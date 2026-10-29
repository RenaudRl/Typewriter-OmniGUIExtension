package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.resourcepack.font.CraftEnginePackRoots
import java.lang.reflect.Method
import java.nio.file.Path

/**
 * The icons of CraftEngine's custom items, read from its generated pack and its resource bundles.
 *
 * Reflection (the same way as [btcrenaud.gui.resourcepack.adapters.CraftEngineRPAdapter]: the loader of the CraftEngine
 * plugin, `Class.forName(name, false, loader)`): `net.momirealms.craftengine.bukkit.api.CraftEngineItems.byId(String)`,
 * static, non-null for a custom item (javap on craft-engine-paper-plugin-26.9.jar). It only tells whether the id is an
 * item of CraftEngine, so that no file is looked up for anything else.
 *
 * Files: `generated/resource_pack.zip` (CraftEngine's default output, `plugins/CraftEngine/config.yml`
 * `./generated/resource_pack.zip`; it holds `assets/<ns>/items/<path>.json`, which CraftEngine writes from the item's
 * `model`), then the pack roots of [CraftEnginePackRoots] (models and textures of the bundles).
 */
internal class CraftEnginePackReader private constructor(
    private val byId: Method,
    private val dataFolder: Path,
) : PackReader {

    override val pluginName = PLUGIN

    override fun describe(id: PackItemId): PackItemHint? = if (byId.invoke(null, id.value) != null) PackItemHint() else null

    override fun files(): PackFiles = PackFiles.first(
        listOf<PackFiles>(ZipPackFiles(dataFolder.resolve(GENERATED_ZIP), confinedTo = dataFolder)) +
            CraftEnginePackRoots.roots(dataFolder).map { DirectoryPackFiles(it, confinedTo = dataFolder) },
    )

    companion object {
        const val PLUGIN = "CraftEngine"
        const val ITEMS_CLASS = "net.momirealms.craftengine.bukkit.api.CraftEngineItems"
        const val BY_ID = "byId"
        const val GENERATED_ZIP = "generated/resource_pack.zip"

        /** The reader, or null (no reader) when the class or `byId(String)` is not there. */
        fun create(loader: ClassLoader?, dataFolder: Path?, itemsClass: String = ITEMS_CLASS): CraftEnginePackReader? {
            if (loader == null || dataFolder == null) return null
            val byId = PackReaders.method(loader, itemsClass, BY_ID, String::class.java, static = true) ?: return null
            return CraftEnginePackReader(byId, dataFolder)
        }
    }
}
