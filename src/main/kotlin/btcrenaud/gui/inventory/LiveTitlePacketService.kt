package btcrenaud.gui.inventory

import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.event.PacketListenerAbstract
import com.github.retrooper.packetevents.event.PacketListenerPriority
import com.github.retrooper.packetevents.event.PacketReceiveEvent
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
 * packet that `setTitle` makes Paper emit is rewritten to carry the compiled [Component]
 * ([PendingTitles] says which packet gets which title).
 *
 * Never falls back to a legacy `setTitle` with a compiled title: without the listener [retitle] does nothing.
 */
internal object LiveTitlePacketService : PacketListenerAbstract(PacketListenerPriority.NORMAL) {

    private val titles = PendingTitles()

    /**
     * Registers the listener.
     *
     * @return false when PacketEvents is not there (or refuses): menus then keep the title they were
     *   opened with, [retitle] answers false.
     */
    fun initialize(): Boolean =
        try {
            PacketEvents.getAPI().eventManager.registerListener(this)
            titles.arm()
            true
        } catch (_: Throwable) {
            false
        }

    fun shutdown() {
        titles.disarm()
        try {
            PacketEvents.getAPI().eventManager.unregisterListener(this)
        } catch (_: Throwable) {
            // PacketEvents may already be shutting down, or never have been there.
        }
    }

    /**
     * Puts [title] on the open window of [playerId] through [send] (which must call `view.setTitle`).
     * Call it from the player's own thread. See [PendingTitles.retitle] for the contract.
     */
    fun retitle(playerId: UUID, title: Component, send: () -> Unit): Boolean = titles.retitle(playerId, title, send)

    override fun onUserDisconnect(event: UserDisconnectEvent) {
        event.user.uuid?.let { titles.forget(it) }
    }

    override fun onPacketReceive(event: PacketReceiveEvent?) {
        if (event == null || event.packetType != PacketType.Play.Client.CLOSE_WINDOW) return
        event.user.uuid?.let { titles.onCloseWindow(it) }
    }

    override fun onPacketSend(event: PacketSendEvent?) {
        if (event == null) return
        when (event.packetType) {
            PacketType.Play.Server.CLOSE_WINDOW -> playerId(event)?.let { titles.onCloseWindow(it) }
            PacketType.Play.Server.OPEN_WINDOW -> {
                val id = playerId(event) ?: return
                val packet = WrapperPlayServerOpenWindow(event)
                val title = titles.onOpenWindow(id, packet.containerId) ?: return
                packet.title = title
                event.markForReEncode(true)
            }
            else -> Unit
        }
    }

    // PacketEvents also forwards packets for which no Bukkit player can be resolved (yet).
    private fun playerId(event: PacketSendEvent): UUID? =
        runCatching { event.getPlayer<Player>() }.getOrNull()?.uniqueId
}
