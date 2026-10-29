package btcrenaud.gui.inventory

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketSendEvent
import com.github.retrooper.packetevents.event.UserDisconnectEvent
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import java.util.UUID

/**
 * Title of an ALREADY open menu, updated without losing its fonts.
 *
 * Decided in the OmniGUI port design (section 3): Paper 1.21.x has no `setTitle(Component)`, and
 * `MenuType`/`InventoryViewBuilder.title(Component)` create a NEW view (the cursor item goes back to
 * the inventory). PacketEvents is a hard requirement of the official Typewriter, so the OPEN_WINDOW
 * packet that `setTitle` makes Paper emit is rewritten to carry the compiled [Component] ([PendingTitles]).
 *
 * Never falls back to a legacy `setTitle` with a compiled title: without the listener [retitle] does nothing.
 */
internal object LiveTitlePacketService : PacketListenerAbstract(PacketListenerPriority.NORMAL) {

    @Volatile
    private var listening = false

    fun initialize() {
        PacketEvents.getAPI().eventManager.registerListener(this)
        listening = true
    }

    fun shutdown() {
        listening = false
        try {
            PacketEvents.getAPI().eventManager.unregisterListener(this)
        } catch (_: Exception) {
            // PacketEvents may already be shutting down.
        }
        PendingTitles.clear()
    }

    /**
     * Puts [title] on the open window of [playerId] through [send] (which must call `view.setTitle`).
     * Call it from the player's own thread.
     *
     * @return false when the listener is not registered: [send] is then NOT run, since it would show
     *   the legacy text of the title. A failing [send] throws, as [PendingTitles.park] does.
     */
    fun retitle(playerId: UUID, title: Component, send: () -> Unit): Boolean {
        if (!listening) return false
        PendingTitles.park(playerId, title, send)
        return true
    }

    override fun onUserDisconnect(event: UserDisconnectEvent) {
        event.user.uuid?.let { PendingTitles.forget(it) }
    }

    override fun onPacketSend(event: PacketSendEvent?) {
        if (event == null || event.packetType != PacketType.Play.Server.OPEN_WINDOW) return
        // PacketEvents also forwards packets for which no Bukkit player can be resolved (yet).
        val player = runCatching { event.getPlayer<Player>() }.getOrNull() ?: return
        val title = PendingTitles.take(player.uniqueId) ?: return
        WrapperPlayServerOpenWindow(event).title = title
        event.markForReEncode(true)
    }
}
