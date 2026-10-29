package btcrenaud.gui.inventory

import net.kyori.adventure.text.Component
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Titles waiting to be written into the OPEN_WINDOW packets that `setTitle` makes Paper emit
 * ([LiveTitlePacketService]).
 *
 * Paper only offers `InventoryView.setTitle(String)` (deprecated), which sends the title as legacy
 * text: every font, `<shift>` and image of a compiled title would be lost. `setTitle` does re-send
 * the window, though, so the compiled [Component] is parked here and the packet picks it up.
 *
 * Several resends can be parked before the first packet is encoded, so each player has a FIFO queue.
 * A packet takes the oldest entry whose container id matches its own ([onOpenWindow]); any other
 * OPEN_WINDOW (another plugin's menu, another window) passes untouched.
 *
 * Matching is by container id and order, not by the legacy text that was sent: two compiled titles
 * that differ only by font share the same legacy text, and the text Paper puts back into the packet is
 * not guaranteed to serialize identically to the one we sent. Packets of one connection are encoded in
 * the order they were sent, which is what makes the FIFO correct.
 *
 * Free of PacketEvents on purpose: the rules are unit-tested without a server. Written from the
 * player's thread, read from the network thread: every access to a queue holds its lock.
 */
internal class PendingTitles(private val nanoTime: () -> Long = System::nanoTime) {

    private class Entry(val containerId: Int, val title: Component, val parkedAt: Long)

    private class PlayerState {
        val queue = ArrayDeque<Entry>()

        /** Id of the window the client has open, as last seen in an OPEN_WINDOW; `null` = unknown (none seen, or closed). */
        var containerId: Int? = null
    }

    private val players = ConcurrentHashMap<UUID, PlayerState>()

    /** False until the packet listener is registered: with nobody to rewrite the packet, nothing is sent. */
    @Volatile
    var armed = false
        private set

    fun arm() {
        armed = true
    }

    fun disarm() {
        armed = false
        players.clear()
    }

    /**
     * Parks [title] for [playerId], then runs [send], which must make Paper emit the OPEN_WINDOW packet
     * (`view.setTitle`).
     *
     * @return false, and [send] is NOT run, when the listener is not armed (the legacy text would show
     *   instead of the title), when no OPEN_WINDOW has been seen yet for the player (the window to retitle
     *   is not identified) or when [MAX_PENDING_PER_PLAYER] resends are already waiting (the player
     *   is not receiving packets; sending more would only pile up). The caller then keeps the old title
     *   as shown and retries later.
     * @throws Throwable what [send] throws, after removing the entry it parked: the next menu opened
     *   must not inherit this title.
     */
    fun retitle(playerId: UUID, title: Component, send: () -> Unit): Boolean {
        if (!armed) return false
        val state = players.computeIfAbsent(playerId) { PlayerState() }
        val entry: Entry
        synchronized(state) {
            purgeExpired(state)
            if (state.queue.size >= MAX_PENDING_PER_PLAYER) return false
            // Unknown window: its opening packet may still be waiting to be encoded, and would take this entry,
            // leaving the packet of the setTitle itself with the legacy text. The next render retries.
            val containerId = state.containerId ?: return false
            entry = Entry(containerId, title, nanoTime())
            state.queue.addLast(entry)
        }
        try {
            send()
        } catch (failure: Throwable) {
            synchronized(state) { state.queue.remove(entry) }
            throw failure
        }
        return true
    }

    /**
     * An OPEN_WINDOW for [playerId] with container id [containerId] is being encoded. Returns the title
     * to write into it, or `null` to leave the packet as it is. Records [containerId] as the open window.
     *
     * Only entries of the window the client has open are parked ([retitle] refuses while it is unknown).
     */
    fun onOpenWindow(playerId: UUID, containerId: Int): Component? {
        val state = players.computeIfAbsent(playerId) { PlayerState() }
        synchronized(state) {
            state.containerId = containerId
            purgeExpired(state)
            val match = state.queue.firstOrNull { it.containerId == containerId } ?: return null
            state.queue.remove(match)
            return match.title
        }
    }

    /** The window of [playerId] closed (either side): what was parked for it will never be sent. */
    fun onCloseWindow(playerId: UUID) {
        val state = players[playerId] ?: return
        synchronized(state) {
            state.queue.clear()
            state.containerId = null
        }
    }

    /** The player left: forget everything about them. */
    fun forget(playerId: UUID) {
        players.remove(playerId)
    }

    /** Number of titles parked for [playerId]. */
    fun pending(playerId: UUID): Int {
        val state = players[playerId] ?: return 0
        synchronized(state) {
            purgeExpired(state)
            return state.queue.size
        }
    }

    private fun purgeExpired(state: PlayerState) {
        val now = nanoTime()
        state.queue.removeIf { now - it.parkedAt > MAX_AGE_NANOS }
    }

    companion object {
        /** Resends allowed to wait for their packet at once, per player. */
        const val MAX_PENDING_PER_PLAYER = 4

        /** Age after which a parked title is dropped: its packet should have been encoded within a tick or two. */
        val MAX_AGE_NANOS: Long = TimeUnit.SECONDS.toNanos(10)
    }
}
