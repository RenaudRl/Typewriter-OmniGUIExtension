package btcrenaud.gui.editor.pack

import net.kyori.adventure.resource.ResourcePackInfo
import net.kyori.adventure.resource.ResourcePackRequest
import net.kyori.adventure.text.minimessage.MiniMessage
import java.net.URI
import java.util.UUID

/**
 * The request that sends the hosted pack to a player.
 *
 * It goes through the resource-pack stack of the client (`sendResourcePacks`, several packs at
 * once), never the single-pack `setResourcePack`: a pack plugin's pack, sent to the same player, is
 * not replaced by ours.
 */
object PackDelivery {

    /** Fixed, so a new version of the pack REPLACES the one the client has instead of stacking next to it. */
    val PACK_ID: UUID = UUID.nameUUIDFromBytes("omnigui:standalone-pack".toByteArray(Charsets.UTF_8))

    /** [prompt] is MiniMessage; blank means no message. [sha1] is the hex hash the client verifies the download against. */
    fun request(uri: URI, sha1: String, prompt: String, required: Boolean): ResourcePackRequest =
        ResourcePackRequest.resourcePackRequest()
            .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1))
            .prompt(prompt.takeIf { it.isNotBlank() }?.let(MiniMessage.miniMessage()::deserialize))
            .required(required)
            .build()
}
