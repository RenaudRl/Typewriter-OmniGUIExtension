package btcrenaud.gui.editor.validation

import btcrenaud.gui.editor.states.StateCondition
import btcrenaud.gui.editor.validation.MenuValidationService.Issue
import btcrenaud.gui.editor.validation.MenuValidationService.Severity
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.bukkit.Material

/** Validates the editor-owned state graph before it can reach the runtime loader. */
internal object StateGraphValidator {

    /** The only keys `StateAwareLayout` looks for: `x:y` or the slot index. */
    private val SLOT_OVERRIDE_KEY = Regex("""\d+(:\d+)?""")

    private const val MAX_STACK = 64

    fun validate(entry: JsonObject, issues: MutableList<Issue>, addressableSize: Int) {
        val states = entry.get("_gui_states")?.takeIf { it.isJsonObject }?.asJsonObject ?: return
        val ids = states.keySet()
        val parents = mutableMapOf<String, String?>()

        for (stateId in ids) {
            val path = "_gui_states.$stateId"
            val state = states.get(stateId)?.takeIf { it.isJsonObject }?.asJsonObject
            if (state == null) {
                issues += Issue(Severity.ERROR, "state.malformed", "Unreadable state.", path = path)
                continue
            }
            val declaredId = state.get("id")?.takeIf { it.isJsonPrimitive }?.asString
            if (declaredId.isNullOrBlank() || declaredId != stateId) {
                issues += Issue(Severity.ERROR, "state.id.invalid", "A state id must be non-empty and equal to its key.", path = "$path/id")
            }
            if (state.get("name")?.takeIf { it.isJsonPrimitive }?.asString.isNullOrBlank()) {
                issues += Issue(Severity.ERROR, "state.name.blank", "A state name cannot be empty.", path = "$path/name")
            }
            val parent = state.get("parentId")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
            parents[stateId] = parent
            if (parent != null && parent !in ids) issues += Issue(Severity.ERROR, "state.parent.missing", "Parent state '$parent' not found.", path = "$path/parentId")

            state.get("conditions")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.forEachIndexed { index, child -> validateCondition(child, "$path/conditions[$index]", issues) }

            validateLayoutOverrides(state, path, addressableSize, issues)
            validateLayerOverrides(state, path, issues)
        }

        reportParentCycles(ids, parents, issues)
    }

    private fun validateCondition(element: JsonElement, path: String, issues: MutableList<Issue>) {
        val value = element.takeIf { it.isJsonObject }?.asJsonObject
        if (value == null) {
            issues += Issue(Severity.ERROR, "state.condition.malformed", "Unreadable state condition.", path = path)
            return
        }
        when (value.get("type")?.takeIf { it.isJsonPrimitive }?.asString) {
            "always" -> Unit
            "fact" -> {
                val factKey = value.get("factKey")?.takeIf { it.isJsonPrimitive }?.asString
                if (factKey.isNullOrBlank()) issues += Issue(Severity.ERROR, "state.condition.fact.missing", "A fact condition must reference a fact.", path = "$path/factKey")
                val operator = value.get("operator")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                if (operator.isNotBlank() && StateCondition.Operator.entries.none {
                        it.name.equals(operator, ignoreCase = true) || it.symbol == operator
                    }) issues += Issue(Severity.ERROR, "state.condition.operator.unknown", "Unknown condition operator '$operator'.", path = "$path/operator")
            }
            "and", "or" -> {
                val children = value.get("conditions")?.takeIf { it.isJsonArray }?.asJsonArray
                if (children == null) issues += Issue(Severity.ERROR, "state.condition.children.missing", "A composite condition must hold a list of conditions.", path = "$path/conditions")
                else children.forEachIndexed { index, child -> validateCondition(child, "$path/conditions[$index]", issues) }
            }
            "not" -> value.get("condition")?.let { validateCondition(it, "$path/condition", issues) }
                ?: issues.add(Issue(Severity.ERROR, "state.condition.inner.missing", "A not condition must hold an inner condition.", path = "$path/condition"))
            else -> issues += Issue(Severity.ERROR, "state.condition.type.unknown", "Unknown state condition type.", path = "$path/type")
        }
    }

    private fun validateLayoutOverrides(
        state: JsonObject,
        path: String,
        addressableSize: Int,
        issues: MutableList<Issue>,
    ) {
        val layout = state.get("layoutOverrides")?.takeIf { it.isJsonObject }?.asJsonObject
        val visible = layout?.intList("visibleSlots")
        val hidden = layout?.intList("hiddenSlots")
        if (visible == null && layout?.has("visibleSlots") == true) issues += Issue(Severity.ERROR, "state.layout.visible.invalid", "visibleSlots must be a list of indices.", path = "$path/layoutOverrides/visibleSlots")
        if (hidden == null && layout?.has("hiddenSlots") == true) issues += Issue(Severity.ERROR, "state.layout.hidden.invalid", "hiddenSlots must be a list of indices.", path = "$path/layoutOverrides/hiddenSlots")
        if (visible != null && hidden != null && visible.intersect(hidden.toSet()).isNotEmpty()) issues += Issue(Severity.ERROR, "state.layout.visibility.conflict", "A slot cannot be both visible and hidden.", path = "$path/layoutOverrides")
        (visible.orEmpty() + hidden.orEmpty()).forEach { index ->
            if (index !in 0 until addressableSize) issues += Issue(Severity.ERROR, "state.layout.slot.outOfBounds", "Slot index $index is outside the inventory ($addressableSize slots).", path = "$path/layoutOverrides")
        }
        val activePage = layout?.get("activePage")?.takeIf { it.isJsonPrimitive }?.asInt
        if (layout?.has("activePage") == true && (activePage == null || activePage < 0)) issues += Issue(Severity.ERROR, "state.layout.page.invalid", "The active page must be an integer, zero or more.", path = "$path/layoutOverrides/activePage")
    }

    private fun validateLayerOverrides(state: JsonObject, path: String, issues: MutableList<Issue>) {
        val overrides = state.get("layerOverrides")?.takeIf { it.isJsonObject }?.asJsonObject
        overrides?.entrySet()?.forEach { (key, raw) ->
            val override = raw.takeIf { it.isJsonObject }?.asJsonObject
            if (override == null) {
                issues += Issue(Severity.ERROR, "state.override.malformed", "Unreadable state override.", path = "$path/layerOverrides.$key")
                return@forEach
            }
            if (!SLOT_OVERRIDE_KEY.matches(key)) {
                issues += Issue(
                    Severity.WARNING, "state.override.key.noEffect",
                    "Override key '$key' is neither 'x:y' nor a slot index: the engine ignores it (a decorative layer is not recomposed per state).",
                    path = "$path/layerOverrides.$key",
                )
            }
            val opacity = override.get("opacity")?.takeIf { it.isJsonPrimitive }?.asDouble
            if (opacity != null && opacity !in 0.0..1.0) issues += Issue(Severity.ERROR, "state.override.opacity.invalid", "Opacity must be between 0 and 1.", path = "$path/layerOverrides.$key/opacity")
            val amount = override.get("amount")?.takeIf { it.isJsonPrimitive }?.asInt
            if (amount != null && amount !in 1..MAX_STACK) issues += Issue(Severity.ERROR, "state.override.amount.invalid", "Amount must be between 1 and $MAX_STACK.", path = "$path/layerOverrides.$key/amount")
            val customModelData = override.get("customModelData")?.takeIf { it.isJsonPrimitive }?.asInt
            if (customModelData != null && customModelData < 0) issues += Issue(Severity.ERROR, "state.override.model.invalid", "Custom model data cannot be negative.", path = "$path/layerOverrides.$key/customModelData")
            val material = override.get("material")?.takeIf { it.isJsonPrimitive }?.asString
            if (material != null && Material.matchMaterial(material) == null) issues += Issue(Severity.ERROR, "state.override.material.invalid", "Unknown Bukkit material '$material'.", path = "$path/layerOverrides.$key/material")
        }
    }

    private fun reportParentCycles(
        ids: Set<String>,
        parents: Map<String, String?>,
        issues: MutableList<Issue>,
    ) {
        for (stateId in ids) {
            val seen = mutableSetOf<String>()
            var current: String? = stateId
            while (current != null && current !in seen) {
                seen += current
                current = parents[current]
            }
            if (current != null) issues += Issue(Severity.ERROR, "state.parent.cycle", "The state inheritance chain is cyclic.", path = "_gui_states.$stateId/parentId")
        }
    }

    private fun JsonObject.intList(name: String): List<Int>? =
        get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull {
            it.takeIf { element -> element.isJsonPrimitive && element.asJsonPrimitive.isNumber }?.asInt
        }
}
