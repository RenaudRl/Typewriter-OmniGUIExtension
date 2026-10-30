package btcrenaud.gui.editor.states

import btcrenaud.gui.api.GuiSlot
import btcrenaud.gui.demo.DemoPackResources
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * A state's slot override as the player sees it. The render draws a slot from its `itemProvider` when it has one
 * (every slot parsed from an entry has one, so names and lore refresh): an override applied to the item of the
 * moment only was redrawn away at once, and the `master` state of the fact tier demo never showed.
 */
class StateOverrideRenderTest {

    /** Distinct stacks that need no server: only their identity is compared. */
    private fun marker(name: String): ItemStack = object : ItemStack() {
        override fun toString() = name
    }

    /**
     * What `MenuSessionService.render` paints for a slot that is not reactive. No Player can be built off-server, and
     * neither the provider nor the restyle of this test reads it: the provider is called with none.
     */
    @Suppress("UNCHECKED_CAST")
    private fun painted(slot: GuiSlot): ItemStack = (slot.itemProvider as ((Player?) -> ItemStack)?)?.invoke(null) ?: slot.item

    @Test
    fun `a restyled slot keeps its restyle when the render redraws it from its item provider`() {
        val authored = marker("authored item")
        val restyled = marker("restyled item")
        val restyle = { item: ItemStack -> if (item === authored) restyled else item }
        val slot = GuiSlot(4, 1, authored, itemProvider = { _: Player? -> authored })

        val result = StateAwareLayout.overridden(slot, LayerOverride(), { item: ItemStack, _: Player? -> restyle(item) }, restyle)

        assertSame(restyled, result.item)
        assertSame(restyled, painted(result))
    }

    @Test
    fun `the master state of the fact tier demo applies to the tier slot at level 20 and not at 19`() {
        val menu = DemoPackResources.load().single { it.get("id").asString == "omnigui_demo_fact_tiers" }
        val states = MenuStateLoader.parseEntryStates(menu.get("_gui_states").toString(), "omnigui_demo_fact_tiers")

        fun active(level: Int) = StateEvaluator.pickActiveState(states) { state ->
            state.conditions.all { StateEvaluator.evaluate(it, { key -> if (key == "omnigui_demo_level") level else null }, { false }) }
        }

        assertEquals(null, active(19))
        val master = assertNotNull(active(20))
        assertEquals("master", master.id)
        assertNotNull(StateAwareLayout.slotOverride(master.layerOverrides, x = 4, y = 1, virtualWidth = 9))
    }
}
