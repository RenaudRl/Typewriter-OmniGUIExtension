package btcrenaud.gui.editor.web

import btcrenaud.gui.EngineLoggerStub
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bukkit.Material
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Why the first editor after a restart waited more than 5 s for its server lists, and what keeps it from happening again. */
class EditorVocabularyServiceTest {

    @Test
    fun `a legacy material is neither tested nor offered`() {
        val asked = mutableListOf<Material>()

        val names = EditorVocabularyService.itemNames(Material.entries) { asked += it; true }

        assertTrue(Material.entries.any { it.isLegacy }, "the bukkit enum still carries legacy materials")
        // Testing one converts it through UnsafeValues.fromLegacy, i.e. initialises CraftLegacy on the server thread.
        assertTrue(asked.none { it.isLegacy })
        assertTrue(names.none { it.startsWith("LEGACY_") })
        assertTrue("STONE" in names)
    }

    @Test
    fun `a build that finished after its request gave up is kept for the next request`() {
        var built = 0
        var firstCall = true
        // The first request times out AFTER the block ran on the server thread: the answer is lost, the work must not be.
        val lateOnce = object : GlobalThread {
            override suspend fun <T> run(block: () -> T): T {
                if (!firstCall) return block()
                firstCall = false
                block()
                withTimeout(1) { delay(10_000) }
                error("unreachable")
            }
        }
        val service = EditorVocabularyService(lateOnce) { built++; """{"success":true}""" }

        assertFailsWith<TimeoutCancellationException> { runBlocking { service.handleFetchVocabulary() } }
        assertEquals("""{"success":true}""", runBlocking { service.handleFetchVocabulary() })

        assertEquals(1, built)
    }

    @Test
    fun `warm-up runs the warm step once and a failing step is logged, never thrown`() {
        EngineLoggerStub.install()
        var warmed = 0
        EditorVocabularyService(GlobalThread.Inline, warm = { warmed++ }) { "x" }.warmUp()
        assertEquals(1, warmed)

        EditorVocabularyService(GlobalThread.Inline, warm = { error("registry gone") }) { "x" }.warmUp()
    }
}
