package btcrenaud.gui

import io.papermc.paper.datacomponent.DataComponentType
import org.bukkit.inventory.ItemRarity
import org.bukkit.inventory.ItemStack
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * `ItemStack.getRarity()` threw `We don't have rarity!` for an item with no explicit rarity, which broke the building of
 * every menu with a button name. No server here: the stack is a stub that answers like Paper does, throwing from the
 * rarity getter of the meta and giving the data component of the item (its type default when none was set).
 */
class EffectiveRarityTest {

    /** `DataComponentTypes.RARITY` cannot be initialised off-server; any instance of the type stands in for it. */
    private val rarityComponent = Proxy.newProxyInstance(
        javaClass.classLoader,
        arrayOf(DataComponentType.Valued::class.java),
    ) { _, _, _ -> null } as DataComponentType.Valued<ItemRarity>

    private fun stack(component: ItemRarity?): ItemStack = object : ItemStack() {
        override fun getRarity(): io.papermc.paper.inventory.ItemRarity = throw IllegalStateException("We don't have rarity! Check hasRarity first!")

        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> getData(type: DataComponentType.Valued<T>): T? =
            if (type === rarityComponent) component as T? else null
    }

    @Test
    fun `an item without explicit rarity gets the default of its type and does not throw`() {
        assertEquals(ItemRarity.COMMON, stack(ItemRarity.COMMON).effectiveRarity(rarityComponent))
    }

    @Test
    fun `a rarer item keeps its rarity`() {
        assertEquals(ItemRarity.EPIC, stack(ItemRarity.EPIC).effectiveRarity(rarityComponent))
    }

    @Test
    fun `an item whose rarity component was removed counts as common`() {
        assertEquals(ItemRarity.COMMON, stack(null).effectiveRarity(rarityComponent))
    }
}
