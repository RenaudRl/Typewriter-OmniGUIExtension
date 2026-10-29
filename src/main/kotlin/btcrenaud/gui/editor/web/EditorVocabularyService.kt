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
    private val build: () -> String = { buildPayload(EntrySchemaRegistry()) },
) {
    @Volatile
    private var payload: String? = null

    suspend fun handleFetchVocabulary(): String = payload ?: globalThread.run(build).also { payload = it }

    private companion object {
        fun buildPayload(schemas: EntrySchemaRegistry): String {
            val result = JsonObject().apply {
                add("materials", namesOf { Material.entries.filter { material -> material.isItem }.map { it.name } })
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
