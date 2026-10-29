package btcrenaud.gui.editor.states

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.api.CompositeLayout
import btcrenaud.gui.api.PaginatedLayout
import btcrenaud.gui.api.SimpleLayout
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The rules of state selection, fact lookup, page on entry and the fail-closed loader, without a server. */
class StateRulesTest {

    init {
        EngineLoggerStub.install()
    }

    private val gated = listOf(StateCondition.AlwaysTrue)

    private fun state(id: String, priority: Int = 0, conditions: List<StateCondition> = gated) =
        MenuStateDefinition(id = id, name = id, priority = priority, conditions = conditions)

    private fun statesOf(vararg states: MenuStateDefinition) = states.associateBy { it.id }

    // ─── Selection: no eligible state means the base layout ────────────────

    @Test
    fun `no fallback when every state fails, not even default`() {
        val states = statesOf(state("default"), state("vip", priority = 5))
        assertNull(StateEvaluator.pickActiveState(states) { false })
    }

    @Test
    fun `highest priority among passing states wins`() {
        val states = statesOf(state("low", 1), state("high", 9), state("mid", 5))
        assertEquals("high", StateEvaluator.pickActiveState(states) { true }?.id)
        assertEquals("mid", StateEvaluator.pickActiveState(states) { it.id != "high" }?.id)
    }

    @Test
    fun `a state without conditions always matches`() {
        val states = statesOf(state("vip", 9), state("base", 0, conditions = emptyList()))
        assertEquals("base", StateEvaluator.pickActiveState(states) { false }?.id)
    }

    @Test
    fun `ties keep declaration order`() {
        val states = statesOf(state("first"), state("second"))
        assertEquals("first", StateEvaluator.pickActiveState(states) { true }?.id)
    }

    // ─── Fact lookup: an entry id first, then a unique name ────────────────

    private val byId = mapOf("abc123" to "entry-id")
    private val byName = mapOf("done_fact" to listOf("entry-name"), "double" to listOf("a", "b"))

    private fun lookup(key: String) = StateEvaluator.lookupFact(key, { byId[it] }, { byName[it].orEmpty() })

    @Test
    fun `an entry id takes precedence`() {
        assertEquals("entry-id", lookup("abc123"))
    }

    @Test
    fun `a unique name is accepted`() {
        assertEquals("entry-name", lookup("done_fact"))
    }

    @Test
    fun `an ambiguous or unknown name designates nothing`() {
        assertNull(lookup("double"))
        assertNull(lookup("unknown"))
    }

    // ─── Page on entry ─────────────────────────────────────────────────────

    @Test
    fun `entering the state forces its page`() {
        assertEquals(1, StateAwareLayout.pageOnStateEntry(stateId = "done", page = 1, appliedFor = null))
    }

    @Test
    fun `an already applied state leaves the navigation free`() {
        assertNull(StateAwareLayout.pageOnStateEntry(stateId = "done", page = 1, appliedFor = "done"))
    }

    @Test
    fun `another state forces its own page`() {
        assertEquals(2, StateAwareLayout.pageOnStateEntry(stateId = "other", page = 2, appliedFor = "done"))
    }

    @Test
    fun `without a page or a state nothing is forced`() {
        assertNull(StateAwareLayout.pageOnStateEntry(stateId = "done", page = null, appliedFor = null))
        assertNull(StateAwareLayout.pageOnStateEntry(stateId = null, page = 1, appliedFor = null))
        assertNull(StateAwareLayout.pageOnStateEntry(stateId = "done", page = -1, appliedFor = null))
    }

    @Test
    fun `paginated grids are found under a composite`() {
        val tree = CompositeLayout(
            children = listOf(
                SimpleLayout(emptyList(), id = "background"),
                PaginatedLayout(pages = emptyList(), id = "pages"),
            ),
            id = "root",
        )
        assertEquals(listOf("pages"), StateAwareLayout.paginatedIds(tree))
    }

    // ─── Loader: fail closed ───────────────────────────────────────────────

    @Test
    fun `an unreadable condition is never satisfied, not dropped`() {
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(mapOf("type" to "bogus")))
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(mapOf("type" to "fact")))
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(mapOf("type" to "not")))
    }

    @Test
    fun `not does not invert an unreadable condition`() {
        val inner = mapOf<String, Any>("type" to "bogus")
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(mapOf("type" to "not", "condition" to inner)))
    }

    @Test
    fun `a state with one unreadable condition keeps its gate`() {
        val json = """{"s":{"id":"s","conditions":[{"type":"fact","factKey":"x","operator":"EQ","value":1},{"type":"bogus"}]}}"""
        val conditions = MenuStateLoader.parseEntryStates(json).getValue("s").conditions
        assertEquals(2, conditions.size)
        assertSame(StateCondition.NEVER, conditions[1])
    }

    private val bogus = mapOf<String, Any>("type" to "bogus")

    private fun fact(operator: Any?) = buildMap<String, Any> {
        put("type", "fact"); put("factKey", "level"); put("value", 5)
        if (operator != null) put("operator", operator)
    }

    @Test
    fun `an unknown or non-text operator is unreadable, not EQ`() {
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(fact("BETWEEN")))
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(fact(7)))
    }

    @Test
    fun `an absent or blank operator is EQ, a known one is read by name or symbol`() {
        val eq = StateCondition.FactCondition("level", StateCondition.Operator.EQ, 5)
        assertEquals(eq, MenuStateLoader.parseCondition(fact(null)))
        assertEquals(eq, MenuStateLoader.parseCondition(fact("")))
        assertEquals(
            StateCondition.FactCondition("level", StateCondition.Operator.GTE, 5),
            MenuStateLoader.parseCondition(fact(">=")),
        )
    }

    @Test
    fun `not over a subtree that holds an unreadable condition is never satisfied`() {
        val or = mapOf("type" to "or", "conditions" to listOf(bogus, fact("EQ")))
        val and = mapOf("type" to "and", "conditions" to listOf(bogus, fact("EQ")))
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(mapOf("type" to "not", "condition" to or)))
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(mapOf("type" to "not", "condition" to and)))
        val deeper = mapOf("type" to "not", "condition" to mapOf("type" to "not", "condition" to or))
        assertSame(StateCondition.NEVER, MenuStateLoader.parseCondition(deeper))
    }

    @Test
    fun `an unreadable child alone keeps or and and as they are, a readable not still inverts`() {
        val or = MenuStateLoader.parseCondition(mapOf("type" to "or", "conditions" to listOf(bogus, mapOf("type" to "always"))))
        assertEquals(StateCondition.OrCondition(listOf(StateCondition.NEVER, StateCondition.AlwaysTrue)), or)
        val notAlways = MenuStateLoader.parseCondition(mapOf("type" to "not", "condition" to mapOf("type" to "always")))
        assertEquals(StateCondition.NotCondition(StateCondition.AlwaysTrue), notAlways)
        assertEquals(false, notAlways === StateCondition.NEVER, "a written not(always) is a real condition")
    }

    @Test
    fun `one unreadable condition is reported once, with the menu and the state`() {
        val warnings = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) { warnings += record.message }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val logger = Logger.getLogger("gui-test")
        logger.addHandler(handler)
        try {
            val json = """{"s":{"id":"s","conditions":[{"type":"not","condition":{"type":"or","conditions":[{"type":"bogus"},{"type":"always"}]}}]}}"""
            MenuStateLoader.parseEntryStates(json, "menu_a")
        } finally {
            logger.removeHandler(handler)
        }
        assertEquals(1, warnings.size, warnings.toString())
        assertEquals(true, "menu 'menu_a' state 's'" in warnings.single(), warnings.single())
    }

    // ─── Evaluation: an undecidable condition is false and is not inverted ──

    private fun evaluate(condition: StateCondition, report: (String) -> Unit = {}) =
        StateEvaluator.evaluate(condition, { null }, { false }, report)

    private fun unknownFact() = StateCondition.FactCondition("ghost", StateCondition.Operator.EQ, 0)

    @Test
    fun `an unknown fact is false, not zero, and is reported`() {
        val reports = mutableListOf<String>()
        assertEquals(false, evaluate(unknownFact(), reports::add))
        assertEquals(listOf("unknown fact 'ghost'"), reports)
    }

    @Test
    fun `has_permission without a node is false for everyone and is reported`() {
        val reports = mutableListOf<String>()
        val blank = StateCondition.FactCondition("", StateCondition.Operator.HAS_PERMISSION, 0)
        assertEquals(false, StateEvaluator.evaluate(blank, { null }, { true }, reports::add))
        assertEquals(1, reports.size)
    }

    @Test
    fun `not does not invert an undecidable condition`() {
        assertEquals(false, evaluate(StateCondition.NotCondition(unknownFact())))
        assertEquals(false, evaluate(StateCondition.NotCondition(StateCondition.OrCondition(listOf(unknownFact(), StateCondition.NEVER)))))
    }

    @Test
    fun `an undecidable child leaves the verdict to the other children`() {
        assertEquals(true, evaluate(StateCondition.OrCondition(listOf(unknownFact(), StateCondition.AlwaysTrue))))
        assertEquals(false, evaluate(StateCondition.AndCondition(listOf(unknownFact(), StateCondition.AlwaysTrue))))
        assertEquals(true, evaluate(StateCondition.NotCondition(StateCondition.AndCondition(listOf(unknownFact(), StateCondition.NEVER)))))
    }

    @Test
    fun `layout overrides and slot content overrides are read from the page`() {
        val json = """{"s":{"id":"s","layoutOverrides":{"visibleSlots":[1,2],"hiddenSlots":[2],"activePage":3},
            "layerOverrides":{"1:0":{"customModelData":7,"amount":3,"lore":["a","b"]}}}}"""
        val state = MenuStateLoader.parseEntryStates(json).getValue("s")
        assertEquals(LayoutOverrides(listOf(1, 2), listOf(2), 3), state.layoutOverrides)
        val override = state.layerOverrides.getValue("1:0")
        assertEquals(7, override.customModelData)
        assertEquals(3, override.amount)
        assertEquals(listOf("a", "b"), override.lore)
    }
}
