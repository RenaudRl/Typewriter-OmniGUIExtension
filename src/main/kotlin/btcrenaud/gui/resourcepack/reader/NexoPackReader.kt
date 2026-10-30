package btcrenaud.gui.resourcepack.reader

import net.kyori.adventure.key.Key
import java.lang.reflect.Method
import java.nio.file.Path

/**
 * The icons of Nexo's custom items, read from its generated pack and its source folder.
 *
 * Reflection through the loader of the Nexo plugin (javap on nexo-1.29.1.jar): the static
 * `com.nexomc.nexo.api.NexoItems.itemFromId(String)` gives the `com.nexomc.nexo.items.ItemBuilder` (null for an unknown
 * id) and its `getItemModel()` the item model `Key`, when the item sets one (Nexo does not by default). A Nexo item has
 * no namespace of its own: the editor writes it `nexo:<id>` (as for the glyphs) and any other namespace is not Nexo's.
 *
 * Optional, each method looked up on its own so that a Nexo that lacks one still gets the icons: `ItemBuilder.getNexoMeta()`
 * then `NexoMeta.getModel()` (`Pack.model`), `getTextureLayers()` (`Pack.texture`), `getTextureVariables()`
 * (`Pack.textures`), whose `team.unnamed.creative.model.ModelTexture.key()` is the texture as the admin wrote it
 * (`nexo:item/ruby`). Those names are SOURCE names, which Nexo's obfuscation never renames.
 *
 * Files, the first source that holds an entry that decodes wins ([DecodablePngFiles]):
 *  - `pack/pack.zip`, the pack Nexo built (`Pack.generation.output_path`, default `plugins/Nexo/pack/pack.zip`). Its
 *    `assets/nexo/items/<id>.json` is the item definition (Nexo's item model is `nexo:<id>` unless the item sets one). With
 *    the default `Pack.obfuscation.type: SIMPLE` the models and textures it points to carry random names: the chain
 *    definition, model, texture still resolves inside the zip. With `FULL` the namespace of the definitions changes too, so
 *    the zip answers nothing and the source folder below does;
 *  - the `pack/` folder (`assets/<namespace>/textures/...` as the admin dropped them, never obfuscated).
 * A pack at another `output_path`, or squashed by PackSquash, is not read: only the source folder is.
 */
internal class NexoPackReader private constructor(
    private val itemFromId: Method,
    private val itemModel: Method,
    private val meta: MetaAccess?,
    private val dataFolder: Path,
) : PackReader {
    private val pack = dataFolder.resolve(PACK_FOLDER)

    override val pluginName = PLUGIN

    override fun describe(id: PackItemId): PackItemHint? {
        if (id.namespace != NAMESPACE) return null
        val item = itemFromId.invoke(null, id.path) ?: return null
        val declared = meta?.of(item)
        val model = (itemModel.invoke(item) as? Key)?.asString() ?: declared?.model
        return PackItemHint(model = model, textures = declared?.textures.orEmpty())
    }

    override fun files(): PackFiles = PackFiles.first(listOf(
        DecodablePngFiles(ZipPackFiles(pack.resolve(PACK_ZIP), confinedTo = dataFolder)),
        // confined to the data folder, not to pack/ itself: a linked pack/ folder is refused too
        DecodablePngFiles(DirectoryPackFiles(pack, confinedTo = dataFolder)),
    ))

    /** What `ItemBuilder.getNexoMeta()` adds: [model] and [textures] as locations, empty when Nexo does not say. */
    internal class Declared(val model: String?, val textures: List<String>)

    internal class MetaAccess(
        private val getNexoMeta: Method,
        private val getModel: Method?,
        private val getTextureLayers: Method?,
        private val getTextureVariables: Method?,
        private val textureKey: Method?,
    ) {
        /** Never throws: the extra hint is a help, and an item that Nexo is rebuilding must still get its icon by the other ways. */
        fun of(item: Any): Declared = try {
            val meta = getNexoMeta.invoke(item)
            if (meta == null) {
                Declared(null, emptyList())
            } else {
                val layers = (getTextureLayers?.invoke(meta) as? Collection<*>).orEmpty()
                val variables = (getTextureVariables?.invoke(meta) as? Map<*, *>)?.values.orEmpty()
                Declared(
                    (getModel?.invoke(meta) as? Key)?.asString(),
                    (layers + variables).mapNotNull { texture -> texture?.let { (textureKey?.invoke(it) as? Key)?.asString() } }.distinct(),
                )
            }
        } catch (_: ReflectiveOperationException) {
            Declared(null, emptyList())
        } catch (_: LinkageError) {
            Declared(null, emptyList())
        } catch (_: RuntimeException) {
            Declared(null, emptyList())
        }
    }

    companion object {
        const val PLUGIN = "Nexo"
        const val NAMESPACE = "nexo"
        const val ITEMS_CLASS = "com.nexomc.nexo.api.NexoItems"
        const val ITEM_BUILDER_CLASS = "com.nexomc.nexo.items.ItemBuilder"
        const val MODEL_TEXTURE_CLASS = "team.unnamed.creative.model.ModelTexture"
        const val ITEM_FROM_ID = "itemFromId"
        const val GET_ITEM_MODEL = "getItemModel"
        const val GET_NEXO_META = "getNexoMeta"
        const val GET_MODEL = "getModel"
        const val GET_TEXTURE_LAYERS = "getTextureLayers"
        const val GET_TEXTURE_VARIABLES = "getTextureVariables"
        const val TEXTURE_KEY = "key"
        const val PACK_FOLDER = "pack"
        const val PACK_ZIP = "pack.zip"

        /** The reader, or null (no reader) when a class or a method is not there. */
        fun create(
            loader: ClassLoader?,
            dataFolder: Path?,
            itemsClass: String = ITEMS_CLASS,
            itemBuilderClass: String = ITEM_BUILDER_CLASS,
            modelTextureClass: String = MODEL_TEXTURE_CLASS,
        ): NexoPackReader? {
            if (loader == null || dataFolder == null) return null
            val itemFromId = PackReaders.method(loader, itemsClass, ITEM_FROM_ID, String::class.java, static = true) ?: return null
            val itemModel = PackReaders.method(loader, itemBuilderClass, GET_ITEM_MODEL, static = false) ?: return null
            return NexoPackReader(itemFromId, itemModel, metaAccess(loader, itemBuilderClass, modelTextureClass), dataFolder)
        }

        /** The optional methods; null when `getNexoMeta()` itself is not there (the other four are looked up one by one). */
        private fun metaAccess(loader: ClassLoader, itemBuilderClass: String, modelTextureClass: String): MetaAccess? {
            val getNexoMeta = PackReaders.method(loader, itemBuilderClass, GET_NEXO_META, static = false) ?: return null
            val nexoMeta = getNexoMeta.returnType.name
            return MetaAccess(
                getNexoMeta,
                PackReaders.method(loader, nexoMeta, GET_MODEL, static = false),
                PackReaders.method(loader, nexoMeta, GET_TEXTURE_LAYERS, static = false),
                PackReaders.method(loader, nexoMeta, GET_TEXTURE_VARIABLES, static = false),
                PackReaders.method(loader, modelTextureClass, TEXTURE_KEY, static = false),
            )
        }
    }
}
