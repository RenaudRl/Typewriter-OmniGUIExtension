package btcrenaud.gui.api

/**
 * The single owner of the slot repetition formula.
 *
 * The runtime ([btcrenaud.gui.GuiSlotBuilder.expandPositions]) and the editor validation
 * ([btcrenaud.gui.editor.validation.MenuValidationService]) each carried their own copy of
 * this maths. A copy that drifts is an editor validating a menu the server draws differently —
 * both now go through here.
 *
 * Semantics, everywhere in the ecosystem:
 * - no `direction` ⇒ ONE position (x, y). `count`, `gap` and `repeatY` then have no effect:
 *   that is a configuration mistake, and validation reports it.
 * - `count` repeats along `direction`.
 * - `repeatY` repeats the WHOLE block on the axis PERPENDICULAR to `direction`: vertically for
 *   `right`/`left`, horizontally for `down`/`up`. It is not "always downwards".
 * - `gap` is a STEP, not a spacing: 1 = adjacent slots, 2 = one empty slot between each. It
 *   applies to both axes.
 * - `count`/`repeatY`/`gap` are coerced to at least 1: the editor serializes an unset value as
 *   `0`. `0 until 0` would silently drop the item, and a step of 0 stacked every copy on the
 *   origin cell — seven `QUEST_SLOT` markers on (1,1), reported as an overlap the author never
 *   wrote.
 */
object SlotRepetition {

    /** The only recognised directions; order matches the `Direction` enum. */
    val DIRECTIONS: List<String> = listOf("right", "left", "down", "up")

    /**
     * The most positions one item may expand to. A whole inventory with the player's own is 90 cells, and a frame may
     * declare a larger scrolled grid; anything past this bound is a typo or a hostile payload (`count = 200000000`
     * once asked for a 1.6 GB list), never a menu.
     */
    const val MAX_POSITIONS: Int = 1024

    /** True when [count] × [repeatY] (each coerced to at least 1) exceeds [MAX_POSITIONS]; [expand] then refuses to repeat. */
    fun exceedsMaxPositions(count: Int, repeatY: Int): Boolean =
        count.coerceAtLeast(1).toLong() * repeatY.coerceAtLeast(1).toLong() > MAX_POSITIONS

    /**
     * Positions occupied by an item, in draw order. A repetition over [MAX_POSITIONS] (see [exceedsMaxPositions]) is
     * refused: the item keeps its single origin cell, as with an unknown direction, and nothing is allocated for it.
     */
    fun expand(x: Int, y: Int, direction: String?, count: Int, gap: Int, repeatY: Int): List<Pair<Int, Int>> {
        val dir = direction?.takeIf { it.isNotBlank() } ?: return listOf(x to y)
        if (dir !in DIRECTIONS) return listOf(x to y)
        if (exceedsMaxPositions(count, repeatY)) return listOf(x to y)

        val rows = repeatY.coerceAtLeast(1)
        val cols = count.coerceAtLeast(1)
        val step = gap.coerceAtLeast(1)
        val positions = ArrayList<Pair<Int, Int>>(rows * cols)
        for (ry in 0 until rows) {
            for (rc in 0 until cols) {
                positions += when (dir) {
                    "right" -> (x + rc * step) to (y + ry * step)
                    "left" -> (x - rc * step) to (y + ry * step)
                    "down" -> (x + ry * step) to (y + rc * step)
                    else -> (x + ry * step) to (y - rc * step) // "up"
                }
            }
        }
        return positions
    }

    /**
     * True when repetition settings are configured while `direction` is missing: they are
     * ignored at render time, and the menu author expects the opposite.
     */
    fun hasOrphanRepetition(direction: String?, count: Int, gap: Int, repeatY: Int): Boolean =
        direction.isNullOrBlank() && (count > 1 || repeatY > 1 || gap > 1)
}
