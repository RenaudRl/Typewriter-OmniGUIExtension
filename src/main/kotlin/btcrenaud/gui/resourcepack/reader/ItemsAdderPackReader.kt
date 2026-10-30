package btcrenaud.gui.resourcepack.reader

import java.lang.reflect.Method
import java.nio.file.Path

/**
 * The icons of ItemsAdder's custom items (`namespace:id`), read from its content folders and its generated pack.
 *
 * Reflection through the loader of the ItemsAdder plugin (javap on ItemsAdder_5.0.0-beta-2.jar, the same names in the
 * API 4.0.17 jar): `dev.lone.itemsadder.api.CustomStack`, static `isInRegistry(String)` and `getInstance(String)`, then
 * `getNamespace()`, `getModelPath()` and `getTextures()` (a raw `List` of texture paths) of the instance. They give the
 * model and the textures the item declares; both are looked up in the pack, never on the strength of what the client sent.
 *
 * Files: `contents/<pack>/resourcepack/assets/...` ([ItemsAdderContentFiles], the sources) then `output/generated.zip`.
 * The zip comes last: ItemsAdder protects it, and on the L7 bench its entries kept their PNG header but no longer decoded
 * (the PNG reads check that they decode, see [PackFiles.isServablePng]). The exact form of `getModelPath()` /
 * `getTextures()` is known from ItemsAdder's documentation, not from a run.
 */
internal class ItemsAdderPackReader private constructor(
    private val isInRegistry: Method,
    private val getInstance: Method,
    private val getNamespace: Method,
    private val getModelPath: Method,
    private val getTextures: Method,
    private val dataFolder: Path,
) : PackReader {

    override val pluginName = PLUGIN

    override fun describe(id: PackItemId): PackItemHint? {
        if (isInRegistry.invoke(null, id.value) != true) return null
        val stack = getInstance.invoke(null, id.value) ?: return null
        val namespace = getNamespace.invoke(stack) as? String ?: id.namespace
        val model = (getModelPath.invoke(stack) as? String)?.takeIf { it.isNotBlank() }?.let { qualified(namespace, it.removeSuffix(".json")) }
        val textures = (getTextures.invoke(stack) as? List<*>).orEmpty().filterIsInstance<String>().flatMap { texture ->
            listOfNotNull(qualified(namespace, texture), texture.takeIf { ':' !in it && it.startsWith("$namespace/") }?.let { qualified(namespace, it.removePrefix("$namespace/")) })
        }
        return PackItemHint(model, textures)
    }

    override fun files(): PackFiles = PackFiles.first(
        // confined to the data folder, not to contents/ itself: a linked contents/ folder is refused too
        listOf(ItemsAdderContentFiles(dataFolder.resolve(CONTENTS), confinedTo = dataFolder), ZipPackFiles(dataFolder.resolve(GENERATED_ZIP), confinedTo = dataFolder)),
    )

    private fun qualified(namespace: String, location: String) = if (':' in location) location else "$namespace:$location"

    companion object {
        const val PLUGIN = "ItemsAdder"
        const val STACK_CLASS = "dev.lone.itemsadder.api.CustomStack"
        const val IS_IN_REGISTRY = "isInRegistry"
        const val GET_INSTANCE = "getInstance"
        const val GET_NAMESPACE = "getNamespace"
        const val GET_MODEL_PATH = "getModelPath"
        const val GET_TEXTURES = "getTextures"
        const val CONTENTS = "contents"
        const val GENERATED_ZIP = "output/generated.zip"

        /** The reader, or null (no reader) when the class or one of its methods is not there. */
        fun create(loader: ClassLoader?, dataFolder: Path?, stackClass: String = STACK_CLASS): ItemsAdderPackReader? {
            if (loader == null || dataFolder == null) return null
            val isInRegistry = PackReaders.method(loader, stackClass, IS_IN_REGISTRY, String::class.java, static = true) ?: return null
            val getInstance = PackReaders.method(loader, stackClass, GET_INSTANCE, String::class.java, static = true) ?: return null
            val getNamespace = PackReaders.method(loader, stackClass, GET_NAMESPACE, static = false) ?: return null
            val getModelPath = PackReaders.method(loader, stackClass, GET_MODEL_PATH, static = false) ?: return null
            val getTextures = PackReaders.method(loader, stackClass, GET_TEXTURES, static = false) ?: return null
            return ItemsAdderPackReader(isInRegistry, getInstance, getNamespace, getModelPath, getTextures, dataFolder)
        }
    }
}
