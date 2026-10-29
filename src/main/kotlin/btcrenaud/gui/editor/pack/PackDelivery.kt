package btcrenaud.gui.editor.pack

import btcrenaud.gui.api.GuiText
import net.kyori.adventure.resource.ResourcePackInfo
import net.kyori.adventure.resource.ResourcePackRequest
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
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

    /**
     * The prompt written as [template] (MiniMessage), or null when it is blank. Each `%placeholder%` takes
     * the text [valueOf] gives it, inserted as plain text like a menu title does (see [GuiText]): a player
     * name such as `<red>` cannot restyle the message.
     */
    fun prompt(template: String, valueOf: (String) -> String): Component? {
        if (template.isBlank()) return null
        val values = mutableListOf<TagResolver>()
        val body = GuiText.substitutePlaceholders(template, values, valueOf)
        return MiniMessage.miniMessage().deserialize(body, TagResolver.resolver(values))
    }

    /** [sha1] is the hex hash the client verifies the download against; a null [prompt] means no message. */
    fun request(uri: URI, sha1: String, prompt: Component?, required: Boolean): ResourcePackRequest =
        ResourcePackRequest.resourcePackRequest()
            .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1))
            .prompt(prompt)
            .required(required)
            .build()

    /** [request] with a [prompt] that is MiniMessage as is, with no placeholder; blank means no message. */
    fun request(uri: URI, sha1: String, prompt: String, required: Boolean): ResourcePackRequest =
        request(uri, sha1, prompt.takeIf { it.isNotBlank() }?.let(MiniMessage.miniMessage()::deserialize), required)
}
