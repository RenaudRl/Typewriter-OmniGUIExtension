package btcrenaud.gui.inventory

import net.kyori.adventure.text.Component
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Titles waiting to be written into the next OPEN_WINDOW packet of a player ([LiveTitlePacketService]).
 *
 * Paper only offers `InventoryView.setTitle(String)` (deprecated), which sends the title as legacy
 * text: every font, `<shift>` and image of a compiled title would be lost. `setTitle` does re-send
 * the window, though, so the compiled [Component] is parked here and the packet picks it up.
 *
 * Kept free of PacketEvents on purpose: the rules below are unit-tested without a server.
 * Written from the player's thread, read from the network thread: a concurrent map.
 */
internal object PendingTitles {

    private val pending = ConcurrentHashMap<UUID, Component>()

    /**
     * Parks [title] for [playerId], then runs [send], which must make Paper emit the OPEN_WINDOW packet
     * (`view.setTitle`). When [send] fails nothing stays parked: the next menu opened must not inherit
     * this title, and the failure goes back to the caller.
     *
     * The entry is not removed after [send]: Paper writes the packet to the network thread after it
     * returns, and removing it here would send that packet without its title. It is taken by the
     * packet ([take]; Paper always emits, even for an identical legacy text) or dropped on disconnect.
     */
    fun park(playerId: UUID, title: Component, send: () -> Unit) {
        pending[playerId] = title
        try {
            send()
        } catch (failure: Throwable) {
            pending.remove(playerId)
            throw failure
        }
    }

    /** The title parked for [playerId], removed: a packet takes it once. */
    fun take(playerId: UUID): Component? = pending.remove(playerId)

    /** Forgets what is parked for [playerId], whose packet will not go out any more (player left). */
    fun forget(playerId: UUID) {
        pending.remove(playerId)
    }

    fun clear() = pending.clear()
}
