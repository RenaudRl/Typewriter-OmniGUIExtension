package btcrenaud.gui.inventory

import net.kyori.adventure.text.Component
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The parked title is taken by the OPEN_WINDOW packet that `setTitle` makes Paper emit. Paper writes
 * that packet to the network thread after `setTitle` returns, so the caller cannot remove the entry
 * afterwards without losing the title: what remains to guarantee is that no entry outlives a packet
 * that will never go out.
 */
class PendingTitlesTest {

    private val player = UUID.randomUUID()
    private val title = Component.text("Four")

    @AfterTest
    fun reset() = PendingTitles.forget(player)

    @Test
    fun `the next packet takes the title once`() {
        PendingTitles.park(player, title) { }

        assertEquals(title, PendingTitles.take(player))
        assertNull(PendingTitles.take(player))
    }

    @Test
    fun `the title is parked before the packet is emitted`() {
        var parkedWhenSent: Component? = null

        PendingTitles.park(player, title) { parkedWhenSent = PendingTitles.take(player) }

        assertEquals(title, parkedWhenSent)
    }

    @Test
    fun `a send that fails leaves nothing parked and reports the failure`() {
        assertFailsWith<IllegalStateException> {
            PendingTitles.park(player, title) { error("window with an immutable title") }
        }

        assertNull(PendingTitles.take(player))
    }

    // The player leaves before the packet is written: their next menu must not inherit this title.
    @Test
    fun `a disconnect before the packet clears the parked title`() {
        PendingTitles.park(player, title) { }

        PendingTitles.forget(player)

        assertNull(PendingTitles.take(player))
    }

    @Test
    fun `a newer title replaces the one still parked for the same player`() {
        val newer = Component.text("Five")
        PendingTitles.park(player, title) { }

        PendingTitles.park(player, newer) { }

        assertEquals(newer, PendingTitles.take(player))
    }

    @Test
    fun `titles of two players do not mix`() {
        val other = UUID.randomUUID()
        PendingTitles.park(player, title) { }
        PendingTitles.park(other, Component.text("Other")) { }

        assertEquals(title, PendingTitles.take(player))
        assertEquals(Component.text("Other"), PendingTitles.take(other))
    }
}
