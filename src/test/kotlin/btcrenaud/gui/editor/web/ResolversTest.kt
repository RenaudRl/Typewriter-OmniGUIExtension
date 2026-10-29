package btcrenaud.gui.editor.web

import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the resolver returns decides the texture and geometry the editor draws. A wrong resolution breaks nothing at
 * run time: it produces a preview that lies without saying so.
 */
class ContainerTypeResolverTest {

    @Test
    fun `an explicit containerType wins over guiType`() {
        assertEquals("BREWING_STAND", ContainerTypeResolver.resolve(explicitContainerType = "BREWING_STAND", guiType = "ANVIL"))
    }

    @Test
    fun `a guiType with a fixed container gives that container`() {
        assertEquals("ANVIL", ContainerTypeResolver.resolve(explicitContainerType = null, guiType = "ANVIL"))
        assertEquals("LOOM", ContainerTypeResolver.resolve(explicitContainerType = null, guiType = "LOOM"))
        assertEquals("CRAFTING_TABLE", ContainerTypeResolver.resolve(null, "CRAFTING_TABLE"))
    }

    @Test
    fun `types sharing a vanilla screen are translated`() {
        assertEquals("MERCHANT", ContainerTypeResolver.resolve(null, "VILLAGER_TRADE"))
        assertEquals("DISPENSER", ContainerTypeResolver.resolve(null, "DROPPER"))
        assertEquals("FURNACE", ContainerTypeResolver.resolve(null, "SMOKER"))
        assertEquals("FURNACE", ContainerTypeResolver.resolve(null, "BLAST_FURNACE"))
    }

    @Test
    fun `a book is not a chest`() {
        assertEquals("BOOK", ContainerTypeResolver.resolve(null, "BOOK"))
        assertEquals("BOOK", ContainerTypeResolver.resolve(null, "BOOK", size = "54"))
    }

    @Test
    fun `a chest takes the height declared by size or inventoryRows, inventoryRows first`() {
        assertEquals("CHEST_3_ROW", ContainerTypeResolver.resolve(null, "CUSTOM", size = "27"))
        assertEquals("CHEST_3_ROW", ContainerTypeResolver.resolve(null, "CUSTOM", size = "SIZE_27"))
        assertEquals("CHEST_1_ROW", ContainerTypeResolver.resolve(null, "CUSTOM", inventoryRows = 1))
        assertEquals("CHEST_2_ROW", ContainerTypeResolver.resolve(null, "CUSTOM", size = "54", inventoryRows = 2))
        assertEquals("CHEST_6_ROW", ContainerTypeResolver.resolve(null, "CUSTOM"))
    }

    @Test
    fun `an out of range height is brought back in range`() {
        assertEquals("CHEST_6_ROW", ContainerTypeResolver.resolve(null, "CHEST", inventoryRows = 12))
        assertEquals("CHEST_1_ROW", ContainerTypeResolver.resolve(null, "CHEST", inventoryRows = 0))
    }

    @Test
    fun `an ender chest keeps its three rows whatever size is declared`() {
        assertEquals("CHEST_3_ROW", ContainerTypeResolver.resolve(null, "ENDER_CHEST", size = "54"))
    }

    @Test
    fun `a missing or unknown guiType falls back on the default, a blank containerType hides nothing`() {
        assertEquals("CHEST_6_ROW", ContainerTypeResolver.resolve(null, null))
        assertEquals("CHEST_6_ROW", ContainerTypeResolver.resolve(null, "NOT_A_TYPE"))
        assertEquals("HOPPER", ContainerTypeResolver.resolve(explicitContainerType = "  ", guiType = "HOPPER"))
    }
}

/** A filter too wide goes unnoticed; one too strict leaves the picker empty and looks like a broken route. */
class EntryTypeFilterTest {

    @Test
    fun `an empty filter admits any type`() {
        assertTrue(EntryTypeFilter.matches("btc.renaud.trigger.SimpleTrigger", emptyList()))
        assertTrue(EntryTypeFilter.matches("", emptyList()))
    }

    @Test
    fun `a type containing one of the fragments is admitted, ignoring case`() {
        assertTrue(EntryTypeFilter.matches("typewriter.fact.PlayerFact", listOf("fact", "variable")))
        assertTrue(EntryTypeFilter.matches("typewriter.Fact.PlayerFact", listOf("FACT")))
    }

    @Test
    fun `a type containing none of the fragments is rejected`() {
        assertFalse(EntryTypeFilter.matches("typewriter.fact.PlayerFact", listOf("sound")))
    }
}

class MenuAliasResolverTest {

    private fun entry(id: String, vararg fields: Pair<String, String>) = JsonObject().apply {
        addProperty("id", id)
        fields.forEach { (key, value) -> addProperty(key, value) }
    }

    @Test
    fun `an entry naming a known menu is an alias of it, whatever the field`() {
        assertEquals(
            mapOf("menu_main_quests" to "quests_gui_main"),
            MenuAliasResolver.resolve(
                setOf("quests_gui_main"),
                listOf(entry("menu_main_quests", "type" to "category_menu", "menu" to "quests_gui_main")),
            ),
        )
        assertEquals("menu_shop", MenuAliasResolver.resolve(setOf("menu_shop"), listOf(entry("open", "shop" to "menu_shop")))["open"])
    }

    @Test
    fun `an entry that opens no menu, or two, is not aliased`() {
        assertTrue(MenuAliasResolver.resolve(setOf("menu_shop"), listOf(entry("ghost", "showMessage" to "visible"))).isEmpty())
        assertTrue(
            MenuAliasResolver.resolve(setOf("a", "b"), listOf(entry("ambiguous", "primary" to "a", "secondary" to "b"))).isEmpty(),
        )
    }

    @Test
    fun `the inherited chassis is not taken for the target`() {
        val aliases = MenuAliasResolver.resolve(
            setOf("menu_shell", "quests_gui_main"),
            listOf(entry("menu_main_quests", "type" to "category_menu", "baseMenuId" to "menu_shell", "menu" to "quests_gui_main")),
        )
        assertEquals("quests_gui_main", aliases["menu_main_quests"])
        assertTrue(MenuAliasResolver.resolve(setOf("menu_shell"), listOf(entry("cat", "baseMenuId" to "menu_shell"))).isEmpty())
    }

    @Test
    fun `a menu does not alias itself and an identity field makes no alias`() {
        assertTrue(MenuAliasResolver.resolve(setOf("shell", "Main"), listOf(entry("Main", "baseMenuId" to "shell"))).isEmpty())
        assertTrue(MenuAliasResolver.resolve(setOf("menu_shop"), listOf(entry("trigger", "name" to "menu_shop"))).isEmpty())
    }
}
