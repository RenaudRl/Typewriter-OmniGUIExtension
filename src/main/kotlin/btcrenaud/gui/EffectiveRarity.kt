package btcrenaud.gui

import io.papermc.paper.datacomponent.DataComponentType
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.inventory.ItemRarity
import org.bukkit.inventory.ItemStack

/**
 * The rarity the client shows for this stack: the one set on it, else the default of its item type.
 *
 * `ItemStack.getRarity()` and `Material.getItemRarity()` (both deprecated for removal) read `ItemMeta.getRarity()`, which
 * throws `We don't have rarity!` for every item that has no explicit rarity, so a menu cannot be built with them. The
 * data component is the value the client uses, prototype default included; [ItemRarity.COMMON] stands in when it was removed.
 *
 * [component] is a seam for tests only: `DataComponentTypes` cannot be initialised without a server.
 *
 * shortcut: the enchantment bump (an enchanted common item shows as rare) is not applied, as the data component does not
 * carry it; upgrade if a menu needs the enchanted colour on a button name.
 */
internal fun ItemStack.effectiveRarity(component: DataComponentType.Valued<ItemRarity> = DataComponentTypes.RARITY): ItemRarity =
    getData(component) ?: ItemRarity.COMMON
