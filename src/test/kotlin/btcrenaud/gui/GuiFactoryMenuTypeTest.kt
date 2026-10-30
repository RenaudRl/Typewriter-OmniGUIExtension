package btcrenaud.gui

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GuiFactoryMenuTypeTest {

    @Test
    fun `the brewing stand opens through its menu type, whose container data Paper 26 accepts`() {
        // Bukkit.createInventory(BREWING) throws "Container data count 3 is smaller than expected 4" on Paper 26.
        assertNotNull(GuiFactory.workstationMenu(GuiType.BREWING_STAND))
    }

    @Test
    fun `a sized chest menu is still created as an inventory carrying the menu holder`() {
        assertNull(GuiFactory.workstationMenu(GuiType.CUSTOM))
    }
}
