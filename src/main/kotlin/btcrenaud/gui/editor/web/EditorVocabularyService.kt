package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.api.EntrySchemaRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.Registry

/**
 * Serves the closed sets the web editor must offer instead of asking for free text.
 *
 * Every list comes from the server that will actually run the menu: a sound, a material or a world offered here exists
 * when the menu opens. That is what lets the editor keep its promise of "no free text where a type exists".
 *
 * The content does not change during the life of the server (Bukkit registries and loaded worlds), so it is built once
 * and reused. It is built on the global thread ([GlobalThread]): the registries and the plugin manager are Bukkit, which
 * no Ktor thread calls. No world access is made: only registries and the world list.
 */
internal class EditorVocabularyService(
    private val globalThread: GlobalThread,
    private val warm: () -> Unit = { itemMaterialNames },
    private val build: () -> String = { buildPayload(EntrySchemaRegistry()) },
) {
    @Volatile
    private var payload: String? = null

    /**
     * The payload is stored by the build itself, on the global thread: a request that gave up after
     * [GlobalThread.TIMEOUT_MILLIS] no longer drops the result, so the editor's next request is served at once
     * instead of paying for a second build.
     */
    suspend fun handleFetchVocabulary(): String =
        payload ?: globalThread.run { payload ?: build().also { payload = it } }

    /**
     * Pays the slow part of the build at server start, on the first global tick, before any editor asks: the first
     * request after a restart used to build the material list on the server thread and outlast the 5 s limit.
     * Only the immutable part is warmed (the payload itself reads worlds and permissions, which plugins add later).
     */
    fun warmUp() = globalThread.fire {
        try {
            warm()
        } catch (failure: Exception) {
            logger.warning("[OmniGUI] Editor vocabulary warm-up failed (${failure.message}); the first editor request builds it.")
        }
    }

    internal companion object {
        /**
         * Item materials by name. A legacy material (`LEGACY_*`, about 500) is never offered, and testing it is
         * costly: `Material.isItem` converts it through `UnsafeValues.fromLegacy`, which initialises CraftLegacy
         * ("Initializing Legacy Material Support") on the server thread, seconds long on a cold start.
         */
        fun itemNames(materials: Collection<Material>, isItem: (Material) -> Boolean = Material::isItem): List<String> =
            materials.filter { !it.isLegacy && isItem(it) }.map { it.name }

        val itemMaterialNames: List<String> by lazy { itemNames(Material.entries) }

        fun buildPayload(schemas: EntrySchemaRegistry): String {
            val result = JsonObject().apply {
                add("materials", namesOf { itemMaterialNames })
                add("sounds", namesOf { Registry.SOUNDS.map { it.key.toString() } })
                add("worlds", namesOf { Bukkit.getWorlds().map { it.name } })
                add("potionEffects", namesOf { Registry.EFFECT.map { it.key.toString() } })
                add("permissions", namesOf { Bukkit.getPluginManager().permissions.map { it.name } })
                add("craftEngineItems", namesOf { craftEngineItemIds() })
                add("contextKeys", namesOf { schemas.contextKeyNames() })
                addProperty("success", true)
            }
            return result.toString()
        }

        /**
         * CraftEngine item ids, read by reflection: the extension only has a `compileOnly` dependency on CraftEngine and
         * must run on a server that does not install it. Path: `CraftEngine.instance().itemManager().orderedItemIds()`.
         */
        fun craftEngineItemIds(): List<String> {
            if (Bukkit.getPluginManager().getPlugin("CraftEngine") == null) return emptyList()
            val craftEngine = Class.forName("net.momirealms.craftengine.core.plugin.CraftEngine")
            val instance = craftEngine.getMethod("instance").invoke(null)
            val itemManager = craftEngine.getMethod("itemManager").invoke(instance)
            val ids = itemManager.javaClass.getMethod("orderedItemIds").invoke(itemManager) as Collection<*>
            return ids.mapNotNull { it?.toString() }
        }

        /** A registry absent from the platform must not deprive the editor of the other lists: that list comes back empty. */
        fun namesOf(source: () -> List<String>): JsonArray {
            val values = runCatching(source).getOrElse { throwable ->
                logger.warning("[OmniGUI] Editor vocabulary: a list is unavailable (${throwable.message})")
                emptyList()
            }
            return JsonArray().apply { values.sorted().forEach { add(it) } }
        }
    }
}
