package btcrenaud.gui.resourcepack.reader

import net.kyori.adventure.key.Key
import java.lang.reflect.Method
import java.nio.file.Path

/**
 * The icons of Nexo's custom items, read from its generated pack.
 *
 * Reflection through the loader of the Nexo plugin (javap on nexo-1.29.1.jar): the static
 * `com.nexomc.nexo.api.NexoItems.itemFromId(String)` gives the `com.nexomc.nexo.items.ItemBuilder` (null for an unknown
 * id) and its `getItemModel()` the item model `Key`, when the item sets one. A Nexo item has no namespace of its own:
 * the editor writes it `nexo:<id>` (as for the glyphs) and any other namespace is not Nexo's.
 *
 * Files: `pack/pack.zip` (the pack Nexo built: `assets/nexo/items/<id>.json`) then the `pack/` folder (the assets as the
 * admin dropped them). Without a model the item definition `assets/nexo/items/<id>.json` is read as is.
 */
internal class NexoPackReader private constructor(
    private val itemFromId: Method,
    private val itemModel: Method,
    private val dataFolder: Path,
) : PackReader {
    private val pack = dataFolder.resolve(PACK_FOLDER)

    override val pluginName = PLUGIN

    override fun describe(id: PackItemId): PackItemHint? {
        if (id.namespace != NAMESPACE) return null
        val item = itemFromId.invoke(null, id.path) ?: return null
        return PackItemHint(model = (itemModel.invoke(item) as? Key)?.asString())
    }

    override fun files(): PackFiles = PackFiles.first(listOf(
        ZipPackFiles(pack.resolve(PACK_ZIP), confinedTo = dataFolder),
        // confined to the data folder, not to pack/ itself: a linked pack/ folder is refused too
        DirectoryPackFiles(pack, confinedTo = dataFolder),
    ))

    companion object {
        const val PLUGIN = "Nexo"
        const val NAMESPACE = "nexo"
        const val ITEMS_CLASS = "com.nexomc.nexo.api.NexoItems"
        const val ITEM_BUILDER_CLASS = "com.nexomc.nexo.items.ItemBuilder"
        const val ITEM_FROM_ID = "itemFromId"
        const val GET_ITEM_MODEL = "getItemModel"
        const val PACK_FOLDER = "pack"
        const val PACK_ZIP = "pack.zip"

        /** The reader, or null (no reader) when a class or a method is not there. */
        fun create(
            loader: ClassLoader?,
            dataFolder: Path?,
            itemsClass: String = ITEMS_CLASS,
            itemBuilderClass: String = ITEM_BUILDER_CLASS,
        ): NexoPackReader? {
            if (loader == null || dataFolder == null) return null
            val itemFromId = PackReaders.method(loader, itemsClass, ITEM_FROM_ID, String::class.java, static = true) ?: return null
            val itemModel = PackReaders.method(loader, itemBuilderClass, GET_ITEM_MODEL, static = false) ?: return null
            return NexoPackReader(itemFromId, itemModel, dataFolder)
        }
    }
}
