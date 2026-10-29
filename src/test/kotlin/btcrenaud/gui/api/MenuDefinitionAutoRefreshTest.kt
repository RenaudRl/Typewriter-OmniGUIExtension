package btcrenaud.gui.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * What the `autoRefreshTitle` field of an `open_gui` entry switches on: only when it is true, on a menu
 * that auto-refreshes, does the refresh rebuild the menu and follow its title. Otherwise the menu keeps
 * the older behaviour (no rebuild).
 *
 * `MenuDefinition` itself cannot be built without a running server (its GuiType touches the inventory
 * registry), so the plan is tested on its own.
 */
class MenuDefinitionAutoRefreshTest {

    private var rebuilds = 0
    private val rebuild: () -> MenuDefinition = { rebuilds++; error("not built in this test") }

    @Test
    fun `autoRefreshTitle off leaves the menu on the older refresh path, no rebuild`() {
        assertNull(TitleFollow.plan(autoRefreshTicks = 20, autoRefreshTitle = false, minTicks = 10, rebuild = rebuild))
        assertEquals(0, rebuilds)
    }

    @Test
    fun `autoRefreshTitle on follows the title at the given pace and rebuilds at each refresh`() {
        val plan = assertNotNull(TitleFollow.plan(autoRefreshTicks = 20, autoRefreshTitle = true, minTicks = 15, rebuild = rebuild))

        assertEquals(15L, plan.minTicks)
        runCatching { plan.rebuild() }
        assertEquals(1, rebuilds)
    }

    @Test
    fun `a menu with no auto-refresh follows nothing, whatever the field says`() {
        assertNull(TitleFollow.plan(autoRefreshTicks = 0, autoRefreshTitle = true, minTicks = 10, rebuild = rebuild))
    }

    @Test
    fun `an auto-refreshing menu is paced even when it does not follow its title (viewport title)`() {
        // autoRefreshTitle off: no TitleFollow, yet a <gui_viewport> title is resent by the refresh.
        assertNull(TitleFollow.plan(autoRefreshTicks = 20, autoRefreshTitle = false, minTicks = 10, rebuild = rebuild))
        assertEquals(10L, TitleFollow.pacingTicks(autoRefreshTicks = 20, minTicks = 10))
        assertEquals(0L, TitleFollow.pacingTicks(autoRefreshTicks = 0, minTicks = 10))
    }
}
