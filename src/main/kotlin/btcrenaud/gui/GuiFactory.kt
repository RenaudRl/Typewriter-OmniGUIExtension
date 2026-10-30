package btcrenaud.gui

import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.BeaconInventory
import org.bukkit.inventory.CartographyInventory
import org.bukkit.inventory.EnchantingInventory
import org.bukkit.inventory.GrindstoneInventory
import org.bukkit.inventory.AnvilInventory
import org.bukkit.inventory.SmithingInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.Merchant
import org.bukkit.inventory.MenuType
import org.bukkit.inventory.MerchantRecipe
import org.bukkit.inventory.meta.BookMeta
import org.bukkit.inventory.view.builder.LocationInventoryViewBuilder
import org.bukkit.plugin.Plugin
import org.bukkit.Material
import org.bukkit.event.inventory.InventoryType

/**
 * Central entry point used to open GUIs. Callers provide a [GuiDefinition] containing the type and any
 * additional data. Internally the implementation dispatches to the correct inventory creation logic.
 */
object GuiFactory {

    /**
     * Views we opened that cannot carry a [GuiInventoryHolder] — the typed vanilla views
     * (anvil, enchanting table...) come from Paper's openXxx methods with a fixed holder.
     * Weak so entries vanish with the inventory; synchronized for Folia region threads.
     */
    private val ownedViews: MutableSet<Inventory> =
        java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(java.util.WeakHashMap())
        )

    /** True when [inventory] was created/opened by this factory (menu, not a real container). */
    fun isOwned(inventory: Inventory?): Boolean =
        inventory != null && (GuiInventoryHolder.owns(inventory) || inventory in ownedViews)

    /**
     * Opens the GUI on the player's scheduler. [onOpened] fires once the window actually
     * exists (possibly a tick later), with the new top inventory — sessions use it to adopt
     * the inventory only after the swap, because the swap's InventoryCloseEvent for the
     * previous menu arrives BEFORE the open completes.
     */
    fun open(player: Player, definition: GuiDefinition, onOpened: ((Inventory) -> Unit)? = null) {
        val plugin: Plugin = Bukkit.getPluginManager().getPlugin("Typewriter") ?: return
        val action = Runnable {
            when (definition.type) {
                GuiType.BOOK -> openBook(player, definition)
                GuiType.VILLAGER_TRADE, GuiType.MERCHANT -> openVillager(player, definition)
                GuiType.CUSTOM -> openSized(player, definition)
                else -> openTyped(player, definition)
            }
            onOpened?.invoke(player.openInventory.topInventory)
        }
        player.scheduler.run(plugin, { _ -> action.run() }, null)
    }

    private fun openBook(player: Player, definition: GuiDefinition) {
        val book = ItemStack(Material.WRITTEN_BOOK)
        val meta = book.itemMeta as? BookMeta
        if (meta != null) {
            val pages = if (definition.bookPages.isNotEmpty()) {
                definition.bookPages
            } else {
                listOf(net.kyori.adventure.text.Component.text(" "))
            }
            // Not `pages(List)`: on 1.21.x it is Adventure's `Book.pages`, returning `Book`, a method Paper 26 no longer
            // has (BookMeta stopped extending Book). `addPages` is void on both; a new book has no page to keep.
            meta.addPages(*pages.toTypedArray())
            book.itemMeta = meta
        }
        player.openBook(book)
    }

    private fun openVillager(player: Player, definition: GuiDefinition) {
        val merchant = player.server.createMerchant()
        if (definition.villagerTrades.isNotEmpty()) {
            merchant.recipes = definition.villagerTrades.map { MerchantRecipe(it) }
        }
        val view = player.openMerchantView(merchant, definition.title)
        // Merchant views can't carry our holder — register so isOwned() knows them.
        view?.topInventory?.let { ownedViews.add(it) }
    }

    fun update(player: Player, definition: GuiDefinition, onOpened: ((Inventory) -> Unit)? = null) {
        val top = player.openInventory.topInventory
        // In-place repaint is only allowed on an inventory WE created. Menu transitions no
        // longer close the previous view first (that close/reopen was the visible flicker),
        // so without this guard a matching REAL container (chest, anvil...) open at this
        // moment would get menu items painted straight into it.
        val ownsTop = isOwned(top)
        val matches = top.type == definition.type.inventoryType ||
            (definition.type == GuiType.CUSTOM && top.size == definition.size?.slots)
        if (ownsTop && matches) {
            applySlotsDiff(top, definition)
            applyTitle(player, definition)
            player.updateInventory()
            onOpened?.invoke(top)
        } else {
            open(player, definition, onOpened)
        }
    }

    /**
     * Live title update on an already-open view. Reactive/scrolled menus recompile
     * their title (viewport shift tags, placeholders) on every render; without this
     * the client keeps the stale title until the inventory is reopened.
     */
    private fun applyTitle(player: Player, definition: GuiDefinition) {
        val title = definition.title ?: return
        // Views without a mutable title (e.g. player inventory) throw: retitle reports it.
        val view = runCatching { player.openInventory }.getOrNull() ?: return
        @Suppress("DEPRECATION") // legacy text: the only thing a window that is not ours can tell
        if (titleNeedsSending(shownTitle(view.topInventory), view.title, title)) retitle(player, title)
    }

    /**
     * True when [title] is not what the client already shows. The Component we sent ([shown]) is
     * authoritative: two titles that differ only by font share the same legacy text, which the
     * legacy comparison ([shownLegacy], the only resource of a window that is not ours) cannot tell apart.
     */
    internal fun titleNeedsSending(
        shown: net.kyori.adventure.text.Component?,
        shownLegacy: String,
        title: net.kyori.adventure.text.Component,
    ): Boolean =
        if (shown != null) btcrenaud.gui.services.TitleCompiler.differs(shown, title) else shownLegacy != legacyTitle(title)

    /** The title [inventory] carries for the client; `null` if it is not one of our windows or it is unknown. */
    internal fun shownTitle(inventory: Inventory): net.kyori.adventure.text.Component? =
        (inventory.holder as? GuiInventoryHolder)?.shownTitle

    /**
     * Sends [title] to the already-open window of [player], unconditionally: the caller decided that the
     * title changed (see `TitleCompiler.differs`). Call it from the player's thread.
     *
     * @return true when the title went out; false when it could not (no packet listener, a window type
     *   whose title is immutable), in which case the caller must not remember it as shown. A window that
     *   refused once is logged once and not tried again: it would fail the same way at every tick.
     */
    internal fun retitle(player: Player, title: net.kyori.adventure.text.Component): Boolean {
        val view = runCatching { player.openInventory }.getOrNull() ?: return false
        val top = view.topInventory
        if (top in refusedTitles) return false
        return try {
            // The legacy text only serves Paper: the packet carries the Component.
            @Suppress("DEPRECATION")
            val sent = btcrenaud.gui.inventory.LiveTitlePacketService.retitle(player.uniqueId, title) {
                view.setTitle(legacyTitle(title))
            }
            if (sent) (top.holder as? GuiInventoryHolder)?.let { it.shownTitle = title }
            sent
        } catch (failure: Exception) {
            refusedTitles.add(top)
            logger.warning("[GUI] The title of ${player.name}'s open window cannot be changed, it stays as opened: $failure")
            false
        }
    }

    /** Windows whose title change failed: weak, so entries vanish with the inventory. */
    private val refusedTitles: MutableSet<Inventory> =
        java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap()))

    private fun legacyTitle(title: net.kyori.adventure.text.Component): String =
        net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().serialize(title)

    /**
     * Applies only the slots whose content actually changed. A full clear() + rewrite
     * forces the client to redraw every stack and produces a visible flicker on
     * fast-refreshing reactive menus. Non-grid containers keep the legacy full apply.
     */
    private fun applySlotsDiff(inventory: Inventory, definition: GuiDefinition) {
        val isSimpleGrid = when (inventory.type) {
            InventoryType.CHEST, InventoryType.BARREL, InventoryType.SHULKER_BOX,
            InventoryType.HOPPER, InventoryType.DISPENSER, InventoryType.DROPPER -> true
            else -> definition.type == GuiType.CUSTOM
        }
        if (!isSimpleGrid) {
            applySlots(inventory, definition)
            return
        }

        val target = arrayOfNulls<ItemStack>(inventory.size)
        drawableSlots(definition).forEach { slot ->
            val index = slot.y * 9 + slot.x
            if (index in 0 until inventory.size) target[index] = slot.item
        }

        for (index in 0 until inventory.size) {
            val current = inventory.getItem(index)
            val wanted = target[index]
            val unchanged = when {
                current == null && wanted == null -> true
                current == null || wanted == null -> false
                else -> current == wanted
            }
            if (!unchanged) {
                inventory.setItem(index, wanted)
            }
        }
    }

    private fun openTyped(player: Player, definition: GuiDefinition) {
        val type = requireNotNull(definition.type.inventoryType) { "No inventory type for ${definition.type}" }
        val title = definition.title ?: ComponentHolder.none()

        val view: InventoryView? = workstationMenu(definition.type)?.let { player.openTitled(it, definition.title) }

        val inventory: Inventory = view?.topInventory
            ?: createOwned(title) { holder -> Bukkit.createInventory(holder, type, title) }
                .also { player.openInventory(it) }

        // MenuType views can't carry our holder — register them so isOwned() knows them.
        ownedViews.add(inventory)

        applySlots(inventory, definition)
        player.updateInventory()
    }

    /**
     * The menu type [type] is opened through, or null for the types opened from `Bukkit.createInventory`. Workstations
     * go through their MenuType because it carries the menu's title: the legacy `openStonecutter` family has no title
     * parameter, so the client showed `container.stonecutter` (L7 bench). The brewing stand too, for another reason:
     * `createInventory(BREWING)` builds its menu with 3 data slots where Paper 26 checks for 4 and throws.
     */
    internal fun workstationMenu(type: GuiType): MenuType.Typed<*, out LocationInventoryViewBuilder<*>>? = when (type) {
        GuiType.GRINDSTONE -> MenuType.GRINDSTONE
        GuiType.CARTOGRAPHY_TABLE -> MenuType.CARTOGRAPHY_TABLE
        GuiType.ENCHANTING_TABLE -> MenuType.ENCHANTMENT
        GuiType.ANVIL -> MenuType.ANVIL
        GuiType.LOOM -> MenuType.LOOM
        GuiType.SMITHING_TABLE -> MenuType.SMITHING
        GuiType.STONECUTTER -> MenuType.STONECUTTER
        GuiType.BREWING_STAND -> MenuType.BREWING_STAND
        else -> null
    }

    private fun openSized(player: Player, definition: GuiDefinition) {
        val size = definition.size?.slots ?: error("${definition.type} GUI requires a size")
        val title = definition.title ?: ComponentHolder.none()
        val inventory = createOwned(title) { holder -> Bukkit.createInventory(holder, size, title) }
        player.openInventory(inventory)
        applySlots(inventory, definition)
        player.updateInventory()
    }

    /**
     * Creates an inventory tagged with a [GuiInventoryHolder] so menu protection can identify it
     * without depending on an active session. See [GuiInventoryHolder]. [title] is what the client is
     * shown on opening, remembered as [GuiInventoryHolder.shownTitle].
     */
    private inline fun createOwned(
        title: net.kyori.adventure.text.Component,
        create: (GuiInventoryHolder) -> Inventory,
    ): Inventory {
        val holder = GuiInventoryHolder().also { it.shownTitle = title }
        return create(holder).also { holder.backing = it }
    }

    /**
     * One slot per coordinate, with the same priority rule as the click path. Menus already go
     * through [btcrenaud.gui.api.SlotOverlay] on the session side; this net covers callers that
     * build a [GuiDefinition] by hand. Already logged upstream, hence no logger here.
     */
    private fun drawableSlots(definition: GuiDefinition): List<btcrenaud.gui.api.GuiSlot> =
        btcrenaud.gui.api.SlotOverlay.collapse(definition.slots, menuId = null, logger = null)

    private fun applySlots(inventory: Inventory, definition: GuiDefinition) {
        // Clear inventory before applying new slots to avoid ghost items
        when (inventory.type) {
            InventoryType.CHEST, InventoryType.PLAYER, InventoryType.ENDER_CHEST, InventoryType.BARREL, InventoryType.SHULKER_BOX, InventoryType.HOPPER, InventoryType.DISPENSER, InventoryType.DROPPER -> {
                inventory.clear()
            }
            InventoryType.GRINDSTONE, InventoryType.CARTOGRAPHY, InventoryType.ENCHANTING, InventoryType.LOOM, InventoryType.FURNACE, InventoryType.BLAST_FURNACE, InventoryType.SMOKER -> {
                for (i in 0 until inventory.size) inventory.setItem(i, null)
            }
            InventoryType.BEACON -> inventory.setItem(0, null)
            InventoryType.LECTERN -> inventory.setItem(0, null)
            else -> {
                // For CUSTOM or others, clearing everything is usually safest if we manage the whole size
                if (definition.type == GuiType.CUSTOM) {
                    inventory.clear()
                }
            }
        }

        drawableSlots(definition).forEach { slot ->
            val index = slot.y * 9 + slot.x
            when (inventory) {
                is org.bukkit.inventory.GrindstoneInventory -> {
                    if (index in 0..2) {
                        inventory.setItem(index, slot.item)
                        when (index) {
                            0 -> inventory.upperItem = slot.item
                            1 -> inventory.lowerItem = slot.item
                            2 -> inventory.result = slot.item
                        }
                    }
                }
                is org.bukkit.inventory.CartographyInventory -> {
                    if (index in 0..2) {
                        if (index == 2) {
                            inventory.result = slot.item
                        }
                        inventory.setItem(index, slot.item)
                    }
                }
                is org.bukkit.inventory.EnchantingInventory -> {
                    if (index in 0..1) {
                        inventory.setItem(index, slot.item)
                        when (index) {
                            0 -> inventory.item = slot.item
                            1 -> inventory.secondary = slot.item
                        }
                    }
                }
                is org.bukkit.inventory.AnvilInventory -> {
                    if (index in 0..2) {
                        inventory.setItem(index, slot.item)
                        when (index) {
                            0 -> inventory.firstItem = slot.item
                            1 -> inventory.secondItem = slot.item
                            2 -> inventory.result = slot.item
                        }
                    }
                }
                is org.bukkit.inventory.SmithingInventory -> {
                    if (index in 0..3) {
                        inventory.setItem(index, slot.item)
                    }
                }
                is org.bukkit.inventory.BeaconInventory -> {
                    if (index == 0) {
                        inventory.item = slot.item
                        inventory.setItem(0, slot.item)
                    }
                }
                is org.bukkit.inventory.LoomInventory -> {
                    if (index in 0..3) {
                        inventory.setItem(index, slot.item)
                    }
                }
                is org.bukkit.inventory.LecternInventory -> {
                    if (index == 0) {
                        inventory.book = slot.item
                        inventory.setItem(0, slot.item)
                    }
                }
                is org.bukkit.inventory.FurnaceInventory -> {
                    if (index in 0..2) {
                        inventory.setItem(index, slot.item)
                    }
                }
                else -> if (index in 0 until inventory.size) {
                    inventory.setItem(index, slot.item)
                }
            }
        }
    }
}

private object ComponentHolder {
    @JvmStatic
    fun none(): net.kyori.adventure.text.Component = net.kyori.adventure.text.Component.empty()
}

/**
 * Opens the workstation [menu] with [title] (its vanilla name when null), away from any block: `checkReachable(false)`
 * keeps it open wherever the player stands, as the merchant view below.
 */
private fun Player.openTitled(
    menu: MenuType.Typed<*, out LocationInventoryViewBuilder<*>>,
    title: net.kyori.adventure.text.Component?,
): InventoryView {
    val builder = menu.builder().checkReachable(false)
    if (title != null) builder.title(title)
    return builder.build(this).also { openInventory(it) }
}

private fun Player.openMerchantView(merchant: Merchant, title: net.kyori.adventure.text.Component?): InventoryView? {
    val builder = MenuType.MERCHANT.builder()
        .merchant(merchant)
        .checkReachable(false)
    if (title != null) {
        builder.title(title)
    }
    val view = builder.build(this)
    openInventory(view)
    return view
}

