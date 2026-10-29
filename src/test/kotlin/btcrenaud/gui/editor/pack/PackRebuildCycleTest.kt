package btcrenaud.gui.editor.pack

import btcrenaud.gui.editor.pack.PackRebuildCycle.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PackRebuildCycleTest {

    private var requests = 0
    private val logged = mutableListOf<String>()

    private fun cycle(automatic: Boolean = true) =
        PackRebuildCycle(automatic, "plugin reload pack", { requests++ }, { logged += it })

    @Test
    fun `a pack that already holds the content is left alone`() {
        val cycle = cycle()
        assertEquals(Outcome.UP_TO_DATE, cycle.published("f1", "f1"))
        assertEquals(0, requests)
        assertTrue(logged.isEmpty())
    }

    @Test
    fun `new content asks the plugin to rebuild, once per fingerprint`() {
        val cycle = cycle()
        assertEquals(Outcome.REBUILD_REQUESTED, cycle.published("f1", null))
        assertEquals(Outcome.ALREADY_HANDLED, cycle.published("f1", null), "a reload that changes nothing does not ask again")
        assertEquals(1, requests)
        assertEquals(Outcome.REBUILD_REQUESTED, cycle.published("f2", "f1"), "other content, other ask")
        assertEquals(2, requests)
    }

    @Test
    fun `with the automatic rebuild off the admin is told the command and nothing runs`() {
        val cycle = cycle(automatic = false)
        assertEquals(Outcome.ADMIN_ACTION_NEEDED, cycle.published("f1", null))
        assertEquals(Outcome.ALREADY_HANDLED, cycle.published("f1", null))
        assertEquals(0, requests)
        assertEquals(1, logged.size, "told once")
        assertTrue("plugin reload pack" in logged.single())
    }

    @Test
    fun `a rebuild that brought the content closes the cycle, so the same content can be asked again later`() {
        val cycle = cycle()
        cycle.published("f1", null)
        assertEquals(Outcome.UP_TO_DATE, cycle.built("f1", "f1"))
        // The plugin was reset to an older pack: the content is asked again.
        assertEquals(Outcome.REBUILD_REQUESTED, cycle.published("f1", "old"))
        assertEquals(2, requests)
    }

    @Test
    fun `a rebuild that did not bring the content is reported, never retried`() {
        val cycle = cycle()
        cycle.published("f1", null)
        assertEquals(Outcome.ADMIN_ACTION_NEEDED, cycle.built("f1", null))
        assertEquals(1, requests, "no second ask")
        assertEquals(1, logged.size)
        assertTrue("plugin reload pack" in logged.single())
    }

    @Test
    fun `a pack built before any content was handed over, or before its rebuild was asked, says nothing`() {
        val cycle = cycle()
        assertEquals(Outcome.ALREADY_HANDLED, cycle.built(null, null))
        assertEquals(Outcome.ALREADY_HANDLED, cycle.built("f1", "older"), "nothing was asked for f1 yet")
        assertTrue(logged.isEmpty())
    }
}
