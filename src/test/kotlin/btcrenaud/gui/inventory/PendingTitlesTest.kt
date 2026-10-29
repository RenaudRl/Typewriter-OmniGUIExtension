package btcrenaud.gui.inventory

import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The parked titles are taken by the OPEN_WINDOW packets that `setTitle` makes Paper emit. Paper writes
 * those packets to the network thread after `setTitle` returns, so several resends can be waiting at once
 * and another plugin's window can be opened in between.
 *
 * The packet listener itself needs PacketEvents, absent at test time: [Server] plays its part (each
 * OPEN_WINDOW goes through [PendingTitles.onOpenWindow], exactly as the listener does).
 */
class PendingTitlesTest {

    private val player = UUID.randomUUID()
    private var now = 0L
    private val titles = PendingTitles { now }.also { it.arm() }

    private val plain: Component = Component.text("Four")
    private val fonted: Component = Component.text("Four").font(Key.key("gui", "ascent_5"))

    /** What the client ends up with for each OPEN_WINDOW the server writes (null = the legacy text, untouched). */
    private inner class Server {
        val written = mutableListOf<Component?>()

        fun openWindow(containerId: Int): Component? = titles.onOpenWindow(player, containerId).also { written += it }

        /** `view.setTitle`: Paper emits the packet of the open window. */
        fun setTitle(containerId: Int): () -> Unit = { openWindow(containerId) }
    }

    @Test
    fun `setTitle makes Paper emit the packet, and the packet carries the compiled title`() {
        val server = Server()
        server.openWindow(5)

        assertTrue(titles.retitle(player, fonted, server.setTitle(5)))

        assertEquals(listOf(null, fonted), server.written)
        assertEquals(0, titles.pending(player))
    }

    @Test
    fun `two resends before the first packet is encoded each reach their own packet`() {
        val server = Server()
        server.openWindow(5)

        // Paper only writes the packets after both calls returned.
        assertTrue(titles.retitle(player, plain) { })
        assertTrue(titles.retitle(player, fonted) { })
        server.openWindow(5)
        server.openWindow(5)

        // Same legacy text, different fonts: only the order tells them apart.
        assertEquals(listOf(null, plain, fonted), server.written)
    }

    @Test
    fun `an OPEN_WINDOW of another window passes intact and does not eat the title`() {
        val server = Server()
        server.openWindow(5)
        assertTrue(titles.retitle(player, fonted) { })

        assertNull(server.openWindow(9), "another plugin's window")
        assertEquals(1, titles.pending(player))
        assertEquals(fonted, server.openWindow(5), "the window the title was meant for")
    }

    @Test
    fun `a window not identified yet is not retitled, so its opening cannot eat the title and leave the setTitle packet legacy`() {
        // Same tick as an opening: the OPEN_WINDOW of the menu is not encoded yet, no id has been seen.
        var sent = false
        assertFalse(titles.retitle(player, fonted) { sent = true }, "refused: the caller retries at its next render")
        assertFalse(sent, "no setTitle, so no legacy packet")
        assertEquals(0, titles.pending(player))

        // The opening goes out and carries no parked title; the retry then works and its packet is rewritten.
        val server = Server()
        server.openWindow(7)
        assertTrue(titles.retitle(player, fonted, server.setTitle(7)))
        assertEquals(listOf(null, fonted), server.written)
    }

    @Test
    fun `a send that fails leaves nothing parked and reports the failure`() {
        Server().openWindow(5)
        assertFailsWith<IllegalStateException> {
            titles.retitle(player, plain) { error("window with an immutable title") }
        }

        assertEquals(0, titles.pending(player))
        assertNull(titles.onOpenWindow(player, 5))
    }

    @Test
    fun `without the packet listener nothing is sent, the legacy text would lose the fonts`() {
        val unarmed = PendingTitles { now }
        var sent = false

        assertFalse(unarmed.retitle(player, plain) { sent = true })

        assertFalse(sent)
        assertEquals(0, unarmed.pending(player))
    }

    @Test
    fun `disarming forgets what was parked`() {
        Server().openWindow(5)
        titles.retitle(player, plain) { }

        titles.disarm()

        assertEquals(0, titles.pending(player))
        assertFalse(titles.retitle(player, plain) { })
    }

    @Test
    fun `a closed window drops what was parked for it`() {
        val server = Server()
        server.openWindow(5)
        titles.retitle(player, plain) { }

        titles.onCloseWindow(player)

        assertEquals(0, titles.pending(player))
        assertNull(server.openWindow(5), "the next window must not inherit the title")
    }

    // The player leaves before the packet is written: their next menu must not inherit the title.
    @Test
    fun `a disconnect before the packet clears the parked titles`() {
        Server().openWindow(5)
        titles.retitle(player, plain) { }

        titles.forget(player)

        assertEquals(0, titles.pending(player))
        assertNull(titles.onOpenWindow(player, 5))
    }

    @Test
    fun `a title whose packet never went out is dropped once it is too old`() {
        Server().openWindow(5)
        titles.retitle(player, plain) { }

        now += PendingTitles.MAX_AGE_NANOS + TimeUnit.MILLISECONDS.toNanos(1)

        assertEquals(0, titles.pending(player))
        assertNull(titles.onOpenWindow(player, 5), "an old title must not land on a later window")
    }

    @Test
    fun `a title still within its age is kept`() {
        Server().openWindow(5)
        titles.retitle(player, plain) { }

        now += PendingTitles.MAX_AGE_NANOS - 1

        assertEquals(1, titles.pending(player))
    }

    @Test
    fun `a player who is not receiving packets cannot pile up resends`() {
        Server().openWindow(5)
        repeat(PendingTitles.MAX_PENDING_PER_PLAYER) { assertTrue(titles.retitle(player, plain) { }) }
        var sent = false

        assertFalse(titles.retitle(player, fonted) { sent = true }, "refused, so the caller keeps the old title as shown")

        assertFalse(sent)
        assertEquals(PendingTitles.MAX_PENDING_PER_PLAYER, titles.pending(player))
    }

    @Test
    fun `titles of two players do not mix`() {
        val other = UUID.randomUUID()
        titles.onOpenWindow(player, 1)
        titles.onOpenWindow(other, 1)
        titles.retitle(player, plain) { }
        titles.retitle(other, Component.text("Other")) { }

        assertEquals(Component.text("Other"), titles.onOpenWindow(other, 1))
        assertEquals(plain, titles.onOpenWindow(player, 1))
    }
}
