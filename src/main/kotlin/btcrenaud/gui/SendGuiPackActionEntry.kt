package btcrenaud.gui

import btcrenaud.gui.editor.pack.GuiPackService
import com.typewritermc.core.books.pages.Colors
import com.typewritermc.core.entries.Ref
import com.typewritermc.core.extension.annotations.Entry
import com.typewritermc.core.extension.annotations.Tags
import com.typewritermc.engine.paper.entry.Criteria
import com.typewritermc.engine.paper.entry.Modifier
import com.typewritermc.engine.paper.entry.TriggerableEntry
import com.typewritermc.engine.paper.entry.entries.ActionEntry
import com.typewritermc.engine.paper.entry.entries.ActionTrigger

/**
 * Sends the GUI resource pack to the player, whenever the admin wants: after a tutorial step, in a menu
 * click, on a custom join flow. The pack, its download address, the prompt and whether it is required
 * are the ones of the `gui_config` entry. Turn its `packSendOnJoin` off to send the pack only through
 * this action. Does nothing when the pack is not hosted or has no public address.
 */
@Entry(
    "send_gui_pack",
    "Send the GUI resource pack to the player",
    Colors.BLUE,
    "mdi:package-down"
)
@Tags("gui", "gui_pack")
class SendGuiPackActionEntry(
    override val id: String = "",
    override val name: String = "",
    override val criteria: List<Criteria> = emptyList(),
    override val modifiers: List<Modifier> = emptyList(),
    override val triggers: List<Ref<TriggerableEntry>> = emptyList(),
) : ActionEntry {
    override fun ActionTrigger.execute() {
        GuiPackService.sendPack(player, context)
    }
}
