package btcrenaud.gui.editor.states

import btcrenaud.gui.editor.api.GuiStateRegistry
import com.typewritermc.engine.paper.logger
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Loads menu states from multiple sources:
 * 1. Entry data JSON (`_gui_states` key)
 * 2. External providers registered via [GuiStateRegistry]
 */
object MenuStateLoader {

    private val gson = Gson()

    /**
     * Resolves all states for a menu, merging entry-defined states
     * with provider-defined states. Entry states take precedence.
     */
    fun loadStates(menuId: String, entryStatesJson: String?): Map<String, MenuStateDefinition> {
        val entryStates = parseEntryStates(entryStatesJson)
        return GuiStateRegistry.getMergedStates(menuId, entryStates)
    }

    /**
     * Parses the `_gui_states` JSON from an entry's data map.
     */
    internal fun parseEntryStates(json: String?): Map<String, MenuStateDefinition> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, Map<String, Any>>>() {}.type
            val raw: Map<String, Map<String, Any>> = gson.fromJson(json, type)
            raw.mapValues { (_, v) -> parseState(v) }
        } catch (e: Exception) {
            logger.warning("[GUI-Editor] Failed to parse menu states: ${e.message}")
            emptyMap()
        }
    }

    private fun parseState(map: Map<String, Any>): MenuStateDefinition {
        val id = map["id"] as? String ?: ""
        val name = map["name"] as? String ?: id
        val description = map["description"] as? String ?: ""
        val parentId = map["parentId"] as? String
        val priority = (map["priority"] as? Number)?.toInt() ?: 0

        @Suppress("UNCHECKED_CAST")
        val conditions = (map["conditions"] as? List<Map<String, Any>>)
            ?.map { parseCondition(it) } ?: emptyList()

        @Suppress("UNCHECKED_CAST")
        val overrides = (map["layerOverrides"] as? Map<String, Map<String, Any>>)
            ?.mapValues { (_, v) -> parseLayerOverride(v) } ?: emptyMap()

        @Suppress("UNCHECKED_CAST")
        val layoutOverrides = parseLayoutOverrides(map["layoutOverrides"] as? Map<String, Any>)

        @Suppress("UNCHECKED_CAST")
        val subStates = (map["subStates"] as? List<Map<String, Any>>)
            ?.map { parseSubState(it) } ?: emptyList()

        return MenuStateDefinition(
            id = id, name = name, description = description,
            parentId = parentId, priority = priority,
            conditions = conditions, layerOverrides = overrides,
            subStates = subStates
        ).also { it.layoutOverrides = layoutOverrides }
    }

    private fun parseSubState(map: Map<String, Any>): SubStateDefinition {
        val id = map["id"] as? String ?: ""
        val name = map["name"] as? String ?: id

        @Suppress("UNCHECKED_CAST")
        val conditions = (map["conditions"] as? List<Map<String, Any>>)
            ?.map { parseCondition(it) } ?: emptyList()

        @Suppress("UNCHECKED_CAST")
        val overrides = (map["layerOverrides"] as? Map<String, Map<String, Any>>)
            ?.mapValues { (_, v) -> parseLayerOverride(v) } ?: emptyMap()

        return SubStateDefinition(id = id, name = name, conditions = conditions, layerOverrides = overrides)
    }

    /**
     * An unreadable condition is [StateCondition.NEVER], never dropped: a dropped condition left its
     * state with fewer gates, up to none (fail-open). `not` does not invert an unreadable condition.
     */
    internal fun parseCondition(map: Map<String, Any>): StateCondition {
        val type = map["type"] as? String ?: return unreadable("no type")
        return when (type) {
            "fact" -> {
                val factKey = map["factKey"] as? String ?: return unreadable("fact without factKey")
                val operator = StateCondition.Operator.fromKey(map["operator"] as? String ?: "EQ")
                val value = (map["value"] as? Number)?.toInt() ?: 0
                StateCondition.FactCondition(factKey, operator, value)
            }
            "and" -> {
                @Suppress("UNCHECKED_CAST")
                val children = (map["conditions"] as? List<Map<String, Any>>)
                    ?.map { parseCondition(it) } ?: emptyList()
                StateCondition.AndCondition(children)
            }
            "or" -> {
                @Suppress("UNCHECKED_CAST")
                val children = (map["conditions"] as? List<Map<String, Any>>)
                    ?.map { parseCondition(it) } ?: emptyList()
                StateCondition.OrCondition(children)
            }
            "not" -> {
                @Suppress("UNCHECKED_CAST")
                val inner = (map["condition"] as? Map<String, Any>)?.let { parseCondition(it) }
                if (inner == null) unreadable("not without condition")
                // Identity, not equality: a written `not(always)` equals NEVER but must still be inverted.
                else if (inner === StateCondition.NEVER) inner
                else StateCondition.NotCondition(inner)
            }
            "always" -> StateCondition.AlwaysTrue
            else -> unreadable("unknown type '$type'")
        }
    }

    private fun unreadable(reason: String): StateCondition {
        logger.warning("[GUI-Editor] Unreadable state condition ($reason): it is never satisfied")
        return StateCondition.NEVER
    }

    private fun parseLayerOverride(map: Map<String, Any>): LayerOverride {
        val override = LayerOverride(
            visible = map["visible"] as? Boolean,
            src = map["src"] as? String,
            unicode = map["unicode"] as? String,
            text = map["text"] as? String,
            color = map["color"] as? String,
            x = (map["x"] as? Number)?.toDouble(),
            y = (map["y"] as? Number)?.toDouble(),
            width = (map["width"] as? Number)?.toDouble(),
            height = (map["height"] as? Number)?.toDouble(),
            opacity = (map["opacity"] as? Number)?.toDouble()
        )
        override.material = (map["material"] as? String)?.let(org.bukkit.Material::matchMaterial)
        override.customModelData = (map["customModelData"] as? Number)?.toInt()
        override.amount = (map["amount"] as? Number)?.toInt()
        override.lore = (map["lore"] as? List<*>)?.filterIsInstance<String>()
        return override
    }

    private fun parseLayoutOverrides(map: Map<String, Any>?): LayoutOverrides {
        if (map == null) return LayoutOverrides()
        fun intList(key: String): List<Int>? = (map[key] as? List<*>)
            ?.mapNotNull { (it as? Number)?.toInt() }
        return LayoutOverrides(
            visibleSlots = intList("visibleSlots"),
            hiddenSlots = intList("hiddenSlots"),
            activePage = (map["activePage"] as? Number)?.toInt(),
        )
    }
}
