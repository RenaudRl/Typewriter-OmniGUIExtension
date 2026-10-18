package btcrenaud.gui.editor.states

import btcrenaud.gui.api.PermissionGate
import com.typewritermc.core.entries.Query
import com.typewritermc.engine.paper.entry.entries.GroupId
import com.typewritermc.engine.paper.entry.entries.ReadableFactEntry
import com.typewritermc.engine.paper.logger
import org.bukkit.entity.Player

/**
 * Evaluates [StateCondition] trees against a player.
 *
 * A fact is read through its own entry ([ReadableFactEntry.readForPlayersGroup]): the entry knows
 * its group and its profile scope. The former lookup searched the player's group by reflection on
 * an API the engine does not expose, fell back to `global` without a word, and never saw a single
 * player fact. The `entryId` / `groupId` parameters of the older signatures are kept for source
 * compatibility and are no longer read.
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
    ): MenuStateDefinition? = pickActiveState(states) { evaluateAll(it.conditions, player) }

    /** Same as [resolveActiveState] without the unused [entryId]; kept for existing callers. */
    fun resolveActiveState(
        states: Map<String, MenuStateDefinition>,
        player: Player,
        entryId: String,
    ): MenuStateDefinition? = resolveActiveState(states, player)

    /**
     * Resolves active sub-states for the given parent state.
     */
    fun resolveActiveSubStates(state: MenuStateDefinition, player: Player): List<SubStateDefinition> =
        activeSubStates(state) { evaluateAll(it, player) }

    /** Same as the two-argument form; [entryId] is kept for existing callers. */
    fun resolveActiveSubStates(
        state: MenuStateDefinition,
        player: Player,
        entryId: String,
    ): List<SubStateDefinition> = resolveActiveSubStates(state, player)

    /**
     * Evaluates a list of conditions — all must be true (AND logic).
     */
    fun evaluateAll(conditions: List<StateCondition>, player: Player): Boolean =
        conditions.all { evaluate(it, player) }

    fun evaluateAll(
        conditions: List<StateCondition>,
        player: Player,
        entryId: String,
        groupId: GroupId,
    ): Boolean = evaluateAll(conditions, player)

    /**
     * Evaluates a single condition recursively.
     */
    fun evaluate(condition: StateCondition, player: Player): Boolean =
        evaluate(condition, { factValue(it, player) }, player::hasPermission)

    fun evaluate(
        condition: StateCondition,
        player: Player,
        entryId: String,
        groupId: GroupId,
    ): Boolean = evaluate(condition, player)

    private fun factValue(factKey: String, player: Player): Int? = lookupFact(
        factKey,
        byId = { Query.findById<ReadableFactEntry>(it) },
        byName = { name -> Query.findWhere<ReadableFactEntry> { it.name == name }.toList() },
    )?.readForPlayersGroup(player)?.value

    companion object {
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
         */
        internal fun evaluate(
            condition: StateCondition,
            readFact: (String) -> Int?,
            hasPermission: (String) -> Boolean,
        ): Boolean = when (condition) {
            is StateCondition.FactCondition -> evaluateFact(condition, readFact, hasPermission)
            is StateCondition.AndCondition -> condition.conditions.all { evaluate(it, readFact, hasPermission) }
            is StateCondition.OrCondition -> condition.conditions.any { evaluate(it, readFact, hasPermission) }
            is StateCondition.NotCondition -> !evaluate(condition.condition, readFact, hasPermission)
            is StateCondition.AlwaysTrue -> true
        }

        private fun evaluateFact(
            condition: StateCondition.FactCondition,
            readFact: (String) -> Int?,
            hasPermission: (String) -> Boolean,
        ): Boolean {
            return runCatching {
                when (condition.operator) {
                    // Same rule as slot gates: a blank key is no condition, for everyone alike —
                    // not "true for operators only", which is what Bukkit answers for `""`.
                    StateCondition.Operator.HAS_PERMISSION -> PermissionGate.admits(condition.factKey, hasPermission)
                    StateCondition.Operator.CONTAINS -> {
                        val stringValue = readFact(condition.factKey)?.toString()
                        stringValue?.contains(condition.value.toString()) == true
                    }
                    // An unknown fact reads 0, as an unset fact does in Typewriter.
                    else -> compareValues(readFact(condition.factKey) ?: 0, condition.operator, condition.value)
                }
            }.onFailure {
                logger.warning("[GUI-Editor] Failed to evaluate fact '${condition.factKey}': ${it.message}")
            }.getOrDefault(false)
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
