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
        val entryStates = parseEntryStates(entryStatesJson, menuId)
        return GuiStateRegistry.getMergedStates(menuId, entryStates)
    }

    /**
     * Parses the `_gui_states` JSON from an entry's data map. [menuId] names the menu in the warnings.
     */
    internal fun parseEntryStates(json: String?, menuId: String = ""): Map<String, MenuStateDefinition> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, Map<String, Any>>>() {}.type
            val raw: Map<String, Map<String, Any>> = gson.fromJson(json, type)
            raw.mapValues { (key, v) -> parseState(v, "menu '$menuId' state '$key'") }
        } catch (e: Exception) {
            logger.warning("[GUI-Editor] Failed to parse menu states: ${e.message}")
            emptyMap()
        }
    }

    private fun parseState(map: Map<String, Any>, origin: String): MenuStateDefinition {
        val id = map["id"] as? String ?: ""
        val name = map["name"] as? String ?: id
        val description = map["description"] as? String ?: ""
        val parentId = map["parentId"] as? String
        val priority = (map["priority"] as? Number)?.toInt() ?: 0

        @Suppress("UNCHECKED_CAST")
        val conditions = (map["conditions"] as? List<Map<String, Any>>)
            ?.map { parseCondition(it, origin) } ?: emptyList()

        @Suppress("UNCHECKED_CAST")
        val overrides = (map["layerOverrides"] as? Map<String, Map<String, Any>>)
            ?.mapValues { (_, v) -> parseLayerOverride(v) } ?: emptyMap()

        @Suppress("UNCHECKED_CAST")
        val layoutOverrides = parseLayoutOverrides(map["layoutOverrides"] as? Map<String, Any>)

        @Suppress("UNCHECKED_CAST")
        val subStates = (map["subStates"] as? List<Map<String, Any>>)
            ?.map { parseSubState(it, origin) } ?: emptyList()

        return MenuStateDefinition(
            id = id, name = name, description = description,
            parentId = parentId, priority = priority,
            conditions = conditions, layerOverrides = overrides,
            subStates = subStates
        ).also { it.layoutOverrides = layoutOverrides }
    }

    private fun parseSubState(map: Map<String, Any>, stateOrigin: String): SubStateDefinition {
        val id = map["id"] as? String ?: ""
        val name = map["name"] as? String ?: id

        @Suppress("UNCHECKED_CAST")
        val conditions = (map["conditions"] as? List<Map<String, Any>>)
            ?.map { parseCondition(it, "$stateOrigin sub-state '$id'") } ?: emptyList()

        @Suppress("UNCHECKED_CAST")
        val overrides = (map["layerOverrides"] as? Map<String, Map<String, Any>>)
            ?.mapValues { (_, v) -> parseLayerOverride(v) } ?: emptyMap()

        return SubStateDefinition(id = id, name = name, conditions = conditions, layerOverrides = overrides)
    }

    /**
     * An unreadable condition is [StateCondition.NEVER], never dropped: a dropped condition left its
     * state with fewer gates, up to none (fail-open). `not` does not invert it, and neither does it
     * invert a subtree that holds one (`not(or(<unreadable>, ...))`): the whole `not` is false.
     * An absent or blank operator is `EQ`; any other unknown operator is unreadable.
     *
     * @param origin names the state in the warning (one warning per unreadable condition).
     */
    internal fun parseCondition(map: Map<String, Any>, origin: String = ""): StateCondition {
        val type = map["type"] as? String ?: return unreadable("no type", origin)
        return when (type) {
            "fact" -> {
                val factKey = map["factKey"] as? String ?: return unreadable("fact without factKey", origin)
                val operator = when (val raw = map["operator"]) {
                    null -> StateCondition.Operator.EQ
                    is String ->
                        if (raw.isBlank()) StateCondition.Operator.EQ
                        else StateCondition.Operator.fromKeyOrNull(raw) ?: return unreadable("unknown operator '$raw'", origin)
                    else -> return unreadable("operator '$raw' is not text", origin)
                }
                val value = (map["value"] as? Number)?.toInt() ?: 0
                StateCondition.FactCondition(factKey, operator, value)
            }
            "and" -> StateCondition.AndCondition(parseChildren(map, origin))
            "or" -> StateCondition.OrCondition(parseChildren(map, origin))
            "not" -> {
                @Suppress("UNCHECKED_CAST")
                val inner = (map["condition"] as? Map<String, Any>)?.let { parseCondition(it, origin) }
                when {
                    inner == null -> unreadable("not without condition", origin)
                    // Already reported where it was found; the `not` itself adds no warning.
                    containsUnreadable(inner) -> StateCondition.NEVER
                    else -> StateCondition.NotCondition(inner)
                }
            }
            "always" -> StateCondition.AlwaysTrue
            else -> unreadable("unknown type '$type'", origin)
        }
    }

    private fun parseChildren(map: Map<String, Any>, origin: String): List<StateCondition> {
        @Suppress("UNCHECKED_CAST")
        return (map["conditions"] as? List<Map<String, Any>>)?.map { parseCondition(it, origin) } ?: emptyList()
    }

    /** Identity, not equality: a written `not(always)` equals NEVER but is a real condition. */
    private fun containsUnreadable(condition: StateCondition): Boolean = condition === StateCondition.NEVER ||
        when (condition) {
            is StateCondition.AndCondition -> condition.conditions.any(::containsUnreadable)
            is StateCondition.OrCondition -> condition.conditions.any(::containsUnreadable)
            is StateCondition.NotCondition -> containsUnreadable(condition.condition)
            is StateCondition.FactCondition, StateCondition.AlwaysTrue -> false
        }

    private fun unreadable(reason: String, origin: String): StateCondition {
        val where = if (origin.isEmpty()) "" else " in $origin"
        logger.warning("[GUI-Editor] Unreadable state condition$where ($reason): it is never satisfied")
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
