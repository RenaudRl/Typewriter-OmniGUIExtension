package btcrenaud.gui.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * This formula is shared by the render path and by the editor validation. A drift here means an
 * editor that green-lights a menu the server draws somewhere else, which is exactly the class of
 * bug that made repeated markers land outside their layout without a word.
 */
class SlotRepetitionTest {

    @Test
    fun `without a direction the slot stays single`() {
        assertEquals(listOf(3 to 2), SlotRepetition.expand(3, 2, null, count = 5, gap = 2, repeatY = 4))
        assertEquals(listOf(3 to 2), SlotRepetition.expand(3, 2, "", count = 5, gap = 2, repeatY = 4))
    }

    @Test
    fun `an unknown direction never multiplies the slot`() {
        assertEquals(listOf(0 to 0), SlotRepetition.expand(0, 0, "sideways", count = 9, gap = 1, repeatY = 1))
    }

    @Test
    fun `count repeats along the direction`() {
        assertEquals(
            listOf(1 to 0, 2 to 0, 3 to 0),
            SlotRepetition.expand(1, 0, "right", count = 3, gap = 1, repeatY = 1),
        )
        assertEquals(
            listOf(4 to 0, 3 to 0),
            SlotRepetition.expand(4, 0, "left", count = 2, gap = 1, repeatY = 1),
        )
    }

    @Test
    fun `gap is a step, not a spacing`() {
        assertEquals(
            listOf(0 to 0, 2 to 0, 4 to 0),
            SlotRepetition.expand(0, 0, "right", count = 3, gap = 2, repeatY = 1),
        )
    }

    @Test
    fun `repeatY repeats on the axis perpendicular to the direction`() {
        // right => the block repeats DOWNWARDS
        assertEquals(
            listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1),
            SlotRepetition.expand(0, 0, "right", count = 2, gap = 1, repeatY = 2),
        )
        // down => the block repeats to the RIGHT
        assertEquals(
            listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1),
            SlotRepetition.expand(0, 0, "down", count = 2, gap = 1, repeatY = 2),
        )
    }

    @Test
    fun `zero counts are treated as one, never as nothing`() {
        assertEquals(listOf(2 to 2), SlotRepetition.expand(2, 2, "right", count = 0, gap = 1, repeatY = 0))
    }

    @Test
    fun `a zero gap steps by one instead of stacking every copy on the origin`() {
        // The editor serializes an untouched 'gap' as 0. A step of 0 put all seven copies of a
        // QUEST_SLOT on (1,1): the codex then rendered seven quests on one cell and OmniGUI
        // reported a slot overlap the author had not written.
        assertEquals(
            (1..7).map { it to 1 },
            SlotRepetition.expand(1, 1, "right", count = 7, gap = 0, repeatY = 1),
        )
        assertEquals(
            listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1),
            SlotRepetition.expand(0, 0, "down", count = 2, gap = -3, repeatY = 2),
        )
    }

    @Test
    fun `a repetition past the bound is refused without allocating it`() {
        // 2e8 positions would be a 1.6 GB list: the test heap would die before the assertion if expand allocated it.
        assertEquals(listOf(4 to 1), SlotRepetition.expand(4, 1, "right", count = 200_000_000, gap = 1, repeatY = 1))
        // The product is computed in Long: 100000 x 100000 must not wrap to a small Int.
        assertEquals(listOf(0 to 0), SlotRepetition.expand(0, 0, "down", count = 100_000, gap = 1, repeatY = 100_000))
        assertTrue(SlotRepetition.exceedsMaxPositions(count = 200_000_000, repeatY = 1))
        assertFalse(SlotRepetition.exceedsMaxPositions(count = 32, repeatY = 32))
        assertEquals(SlotRepetition.MAX_POSITIONS, SlotRepetition.expand(0, 0, "right", count = 32, gap = 1, repeatY = 32).size)
    }

    @Test
    fun `repetition settings without a direction are reported`() {
        assertTrue(SlotRepetition.hasOrphanRepetition(null, count = 4, gap = 1, repeatY = 1))
        assertTrue(SlotRepetition.hasOrphanRepetition(null, count = 1, gap = 2, repeatY = 1))
        assertTrue(SlotRepetition.hasOrphanRepetition("", count = 1, gap = 1, repeatY = 3))
        assertFalse(SlotRepetition.hasOrphanRepetition(null, count = 1, gap = 1, repeatY = 1))
        assertFalse(SlotRepetition.hasOrphanRepetition("right", count = 4, gap = 2, repeatY = 2))
    }
}
