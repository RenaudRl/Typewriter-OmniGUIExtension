package btcrenaud.gui.editor.states

import btcrenaud.gui.EngineLoggerStub
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Replays against the engine the case table the web editor replays on its side
 * (`gui-editor-web/src/model/states.test.ts`): the file is the same
 * (`src/test/resources/fixtures/stateCases.json`), so the editor and the game cannot diverge without
 * one of the two tests failing. The engine is the reference.
 */
class StateCasesTest {

    init {
        EngineLoggerStub.install()
    }

    private val table: JsonObject = javaClass.getResourceAsStream("/fixtures/stateCases.json")!!
        .bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }

    private class Viewer(case: JsonObject) {
        private val facts = case.getAsJsonObject("facts").entrySet().associate { (key, value) -> key to value.asInt }
        private val permissions = case.getAsJsonArray("permissions").map { it.asString }.toSet()

        fun passes(condition: StateCondition): Boolean =
            StateEvaluator.evaluate(condition, { facts[it] }, { it in permissions })

        fun passesAll(conditions: List<StateCondition>): Boolean = conditions.all(::passes)
    }

    /** A one-entry `_gui_states` page as the editor writes it (the id is in the body). */
    private fun load(states: Map<String, JsonObject>): Map<String, MenuStateDefinition> {
        val json = JsonObject()
        states.forEach { (id, state) -> json.add(id, state.deepCopy().apply { addProperty("id", id) }) }
        return MenuStateLoader.parseEntryStates(json.toString())
    }

    private fun cases(name: String): List<JsonObject> = table.getAsJsonArray(name).map { it.asJsonObject }

    @Test
    fun `table is not empty`() {
        assertTrue(cases("conditionCases").size >= 50 && cases("stateCases").isNotEmpty() && cases("subStateCases").isNotEmpty())
    }

    @Test
    fun `conditions evaluate as the shared table says`() {
        val mismatches = cases("conditionCases").mapNotNull { case ->
            val state = JsonObject().apply { add("conditions", JsonArray().apply { add(case.get("condition")) }) }
            val conditions = load(mapOf("s" to state)).getValue("s").conditions
            val actual = Viewer(case).passesAll(conditions)
            "${case.get("name").asString}: expected ${case.get("expected").asBoolean}, engine says $actual"
                .takeIf { actual != case.get("expected").asBoolean }
        }
        assertEquals(emptyList(), mismatches)
    }

    @Test
    fun `active state is picked as the shared table says`() {
        val mismatches = cases("stateCases").mapNotNull { case ->
            val states = load(case.getAsJsonObject("states").entrySet().associate { (id, body) -> id to body.asJsonObject })
            val viewer = Viewer(case)
            val actual = StateEvaluator.pickActiveState(states) { viewer.passesAll(it.conditions) }?.id
            val expected = case.get("expectedActive").takeIf { !it.isJsonNull }?.asString
            "${case.get("name").asString}: expected $expected, engine says $actual".takeIf { actual != expected }
        }
        assertEquals(emptyList(), mismatches)
    }

    @Test
    fun `sub-states apply as the shared table says`() {
        val mismatches = cases("subStateCases").mapNotNull { case ->
            val state = load(mapOf("s" to case.getAsJsonObject("state"))).getValue("s")
            val viewer = Viewer(case)
            val actual = StateEvaluator.activeSubStates(state, viewer::passesAll).map { it.id }.sorted()
            val expected = case.getAsJsonArray("expectedSubStates").map { it.asString }.sorted()
            "${case.get("name").asString}: expected $expected, engine says $actual".takeIf { actual != expected }
        }
        assertEquals(emptyList(), mismatches)
    }

    @Test
    fun `inheritance merges overrides as the shared table says`() {
        val mismatches = cases("inheritanceCases").mapNotNull { case ->
            val states = load(case.getAsJsonObject("states").entrySet().associate { (id, body) -> id to body.asJsonObject })
            val active = states.getValue(case.get("active").asString)
            val viewer = Viewer(case)
            val chain = StateAwareLayout.stateChain(states, active)
            val overrides = StateAwareLayout.mergedLayerOverrides(chain, StateEvaluator.activeSubStates(active, viewer::passesAll))
                .mapValues { (_, o) -> listOfNotNull(o.text?.let { "text" to it }, o.color?.let { "color" to it }).toMap() }
            val expected = case.getAsJsonObject("expectedOverrides").entrySet()
                .associate { (key, o) -> key to o.asJsonObject.entrySet().associate { (k, v) -> k to v.asString } }
            val layout = StateAwareLayout.mergedLayoutOverrides(chain)
            val expectedLayout = case.getAsJsonObject("expectedLayout").let { l ->
                LayoutOverrides(
                    visibleSlots = l.getAsJsonArray("visibleSlots")?.map { it.asInt },
                    hiddenSlots = l.getAsJsonArray("hiddenSlots")?.map { it.asInt },
                    activePage = l.get("activePage")?.asInt,
                )
            }
            "${case.get("name").asString}: expected $expected / $expectedLayout, engine says $overrides / $layout"
                .takeIf { overrides != expected || layout != expectedLayout }
        }
        assertEquals(emptyList(), mismatches)
    }

    @Test
    fun `override keys take effect as the shared table says`() {
        val width = 9
        val mismatches = cases("overrideKeyCases").mapNotNull { case ->
            val key = case.get("key").asString
            val overrides = mapOf(key to LayerOverride(text = "x"))
            val actual = (0 until width).any { x ->
                (0 until width).any { y -> StateAwareLayout.slotOverride(overrides, x, y, width) != null }
            }
            val expected = case.get("takesEffect").asBoolean
            "${case.get("name").asString}: expected $expected, engine says $actual".takeIf { actual != expected }
        }
        assertEquals(emptyList(), mismatches)
    }
}
