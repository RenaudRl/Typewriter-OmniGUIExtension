package btcrenaud.gui.editor.states

import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.entry.entries.GroupId
import com.typewritermc.engine.paper.entry.entries.ReadableFactEntry
import com.typewritermc.engine.paper.logger
import org.bukkit.entity.Player
import java.util.concurrent.ConcurrentHashMap

/**
 * Evaluates [StateCondition] trees against a player.
 *
 * A fact is read through its own entry ([ReadableFactEntry.readForPlayersGroup]): the entry knows
 * its group and its profile scope. The former lookup searched the player's group by reflection on
 * an API the engine does not expose, fell back to `global` without a word, and never saw a single
 * player fact. The `groupId` parameter of the older signatures is kept for source compatibility and
 * is no longer read; `entryId` only names the menu in the warnings.
 *
 * Fail-closed: a condition that cannot be decided (unknown fact, `has_permission` without a key) is
 * false, never "true for lack of information", and is reported once per menu.
 */
class StateEvaluator {

    /**
     * Resolves the active state for a menu.
     *
     * Evaluates all states in priority order (highest first).
     * Returns the first state whose conditions are all satisfied, or null (the base layout) when
     * none is. See [pickActiveState].
     */
    fun resolveActiveState(
        states: Map<String, MenuStateDefinition>,
        player: Player,
    ): MenuStateDefinition? = resolveActiveState(states, player, UNKNOWN_ENTRY)

    /** Same as the two-argument form; [entryId] only names the menu in the warnings. */
    fun resolveActiveState(
        states: Map<String, MenuStateDefinition>,
        player: Player,
        entryId: String,
    ): MenuStateDefinition? = pickActiveState(states) { evaluateAllFor(it.conditions, player, entryId) }

    /**
     * Resolves active sub-states for the given parent state.
     */
    fun resolveActiveSubStates(state: MenuStateDefinition, player: Player): List<SubStateDefinition> =
        resolveActiveSubStates(state, player, UNKNOWN_ENTRY)

    /** Same as the two-argument form; [entryId] only names the menu in the warnings. */
    fun resolveActiveSubStates(
        state: MenuStateDefinition,
        player: Player,
        entryId: String,
    ): List<SubStateDefinition> = activeSubStates(state) { evaluateAllFor(it, player, entryId) }

    /**
     * Evaluates a list of conditions — all must be true (AND logic).
     */
    fun evaluateAll(conditions: List<StateCondition>, player: Player): Boolean =
        evaluateAllFor(conditions, player, UNKNOWN_ENTRY)

    fun evaluateAll(
        conditions: List<StateCondition>,
        player: Player,
        entryId: String,
        groupId: GroupId,
    ): Boolean = evaluateAllFor(conditions, player, entryId)

    /**
     * Evaluates a single condition recursively.
     */
    fun evaluate(condition: StateCondition, player: Player): Boolean =
        evaluateFor(condition, player, UNKNOWN_ENTRY)

    fun evaluate(
        condition: StateCondition,
        player: Player,
        entryId: String,
        groupId: GroupId,
    ): Boolean = evaluateFor(condition, player, entryId)

    private fun evaluateAllFor(conditions: List<StateCondition>, player: Player, entryId: String): Boolean =
        conditions.all { evaluateFor(it, player, entryId) }

    private fun evaluateFor(condition: StateCondition, player: Player, entryId: String): Boolean =
        evaluate(condition, { factValue(it, player) }, player::hasPermission) { warnOnce(entryId, it) }

    private fun factValue(factKey: String, player: Player): Int? = lookupFact(
        factKey,
        byId = { Query.findById<ReadableFactEntry>(it) },
        byName = { name -> Query.findWhere<ReadableFactEntry> { it.name == name }.toList() },
    )?.readForPlayersGroup(player)?.value

    companion object {
        private const val UNKNOWN_ENTRY = "?"

        /** (entry, problem) pairs already reported: a condition is evaluated at every render. */
        private val reported = ConcurrentHashMap.newKeySet<Pair<String, String>>()

        private fun warnOnce(entryId: String, problem: String) {
            if (reported.add(entryId to problem)) {
                logger.warning("[GUI-Editor] State condition of menu '$entryId' is never satisfied: $problem")
            }
        }

        /**
         * Highest priority first (ties keep declaration order); empty conditions always match.
         *
         * No fallback when nothing matches: the former fallback to the `AlwaysTrue` state, then
         * `default`, then the first state applied a state whose conditions had just failed, and the
         * editor preview, which shows the base layout, disagreed.
         */
        internal fun pickActiveState(
            states: Map<String, MenuStateDefinition>,
            passes: (MenuStateDefinition) -> Boolean,
        ): MenuStateDefinition? = states.values
            .sortedByDescending { it.priority }
            .firstOrNull { it.conditions.isEmpty() || passes(it) }

        /**
         * The fact a condition names: `factKey` is a free field, so an entry id first, then a
         * name, only when exactly one fact carries it (an ambiguous name designates nothing).
         */
        internal fun <T> lookupFact(key: String, byId: (String) -> T?, byName: (String) -> List<T>): T? =
            byId(key) ?: byName(key).singleOrNull()

        /** Sub-states that apply: a sub-state without conditions never does. */
        internal fun activeSubStates(
            state: MenuStateDefinition,
            passes: (List<StateCondition>) -> Boolean,
        ): List<SubStateDefinition> = state.subStates.filter { it.conditions.isNotEmpty() && passes(it.conditions) }

        /**
         * Evaluates one condition tree. The player is reduced to what the rules need — [readFact]
         * (null = unknown fact) and [hasPermission] — so the rules run, and are tested against the
         * web editor's copy (`stateCases.json`), without a server.
         *
         * Fail-closed: a condition that cannot be decided (unknown fact, `has_permission` without a
         * node, a fact that throws) is neither true nor false, and `not` does not invert it; the tree
         * answers false unless the rest of it decides otherwise (`or` with a true child, `and` with a
         * false one). [report] receives what made a condition undecidable.
         */
        internal fun evaluate(
            condition: StateCondition,
            readFact: (String) -> Int?,
            hasPermission: (String) -> Boolean,
            report: (String) -> Unit = {},
        ): Boolean = decide(condition, readFact, hasPermission, report) == true

        /** The three-valued answer: null = undecidable. */
        private fun decide(
            condition: StateCondition,
            readFact: (String) -> Int?,
            hasPermission: (String) -> Boolean,
            report: (String) -> Unit,
        ): Boolean? {
            fun decide(child: StateCondition) = decide(child, readFact, hasPermission, report)
            return when (condition) {
                is StateCondition.FactCondition -> decideFact(condition, readFact, hasPermission, report)
                is StateCondition.AndCondition -> {
                    val answers = condition.conditions.map { decide(it) }
                    if (false in answers) false else if (null in answers) null else true
                }
                is StateCondition.OrCondition -> {
                    val answers = condition.conditions.map { decide(it) }
                    if (true in answers) true else if (null in answers) null else false
                }
                is StateCondition.NotCondition -> decide(condition.condition)?.not()
                is StateCondition.AlwaysTrue -> true
            }
        }

        private fun decideFact(
            condition: StateCondition.FactCondition,
            readFact: (String) -> Int?,
            hasPermission: (String) -> Boolean,
            report: (String) -> Unit,
        ): Boolean? {
            val key = condition.factKey
            return runCatching {
                when (condition.operator) {
                    // A state gated on a permission nobody named must not open to everyone.
                    StateCondition.Operator.HAS_PERMISSION ->
                        if (key.isBlank()) undecidable(report, "has_permission without a permission node")
                        else hasPermission(key)
                    else -> {
                        val actual = readFact(key)
                        when {
                            actual == null -> undecidable(report, "unknown fact '$key'")
                            condition.operator == StateCondition.Operator.CONTAINS ->
                                actual.toString().contains(condition.value.toString())
                            else -> compareValues(actual, condition.operator, condition.value)
                        }
                    }
                }
            }.onFailure {
                logger.warning("[GUI-Editor] Failed to evaluate fact '$key': ${it.message}")
            }.getOrNull()
        }

        private fun undecidable(report: (String) -> Unit, problem: String): Boolean? {
            report(problem)
            return null
        }

        private fun compareValues(actual: Int, operator: StateCondition.Operator, expected: Int): Boolean {
            return when (operator) {
                StateCondition.Operator.EQ -> actual == expected
                StateCondition.Operator.NEQ -> actual != expected
                StateCondition.Operator.GT -> actual > expected
                StateCondition.Operator.LT -> actual < expected
                StateCondition.Operator.GTE -> actual >= expected
                StateCondition.Operator.LTE -> actual <= expected
                else -> false
            }
        }
    }
}
