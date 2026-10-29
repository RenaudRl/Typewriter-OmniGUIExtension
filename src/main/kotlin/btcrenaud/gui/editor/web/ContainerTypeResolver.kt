package btcrenaud.gui.editor.web

/**
 * Resolves the container an entry actually opens in game, as the keys the web editor uses to pick a background
 * texture and slot geometry.
 *
 * The editor canvas is driven by `containerType`, a field only `open_gui` entries carry. Extension menus declare their
 * container through `guiType` instead, so without this translation every one of them was drawn as a six-row chest.
 *
 * Resolution order: an explicit `containerType` always wins, then `guiType`, then the six-row chest default. Anything
 * not named in [FIXED_CONTAINERS] is treated as chest-shaped and keeps its declared height, taken from `size` (slot
 * count) or `inventoryRows` (row count).
 *
 * The mapping is stated here by name rather than read from [btcrenaud.gui.GuiType] so that it stays a pure function:
 * `GuiType` initialises Bukkit's `InventoryType`, which no unit test can load. An unknown name degrades to the default.
 */
internal object ContainerTypeResolver {

    const val DEFAULT = "CHEST_6_ROW"

    private const val SLOTS_PER_ROW = 9
    private const val MAX_ROWS = 6

    /**
     * `guiType` name to editor container key, for every type whose slot count the container imposes. Several names share
     * one entry because vanilla reuses the same screen (a dropper is drawn as a dispenser, a smoker and a blast furnace
     * as a furnace, a villager trade as a merchant). `BOOK` has no inventory at all: it is listed so that a book menu
     * stops being drawn as a six-row chest.
     */
    private val FIXED_CONTAINERS = mapOf(
        "ANVIL" to "ANVIL",
        "BARREL" to "BARREL",
        "BEACON" to "BEACON",
        "BLAST_FURNACE" to "FURNACE",
        "BOOK" to "BOOK",
        "BREWING_STAND" to "BREWING_STAND",
        "CARTOGRAPHY_TABLE" to "CARTOGRAPHY_TABLE",
        "CRAFTING_TABLE" to "CRAFTING_TABLE",
        "DISPENSER" to "DISPENSER",
        "DROPPER" to "DISPENSER",
        "ENCHANTING_TABLE" to "ENCHANTING_TABLE",
        "ENDER_CHEST" to "CHEST_3_ROW",
        "FURNACE" to "FURNACE",
        "GRINDSTONE" to "GRINDSTONE",
        "HOPPER" to "HOPPER",
        "LOOM" to "LOOM",
        "MERCHANT" to "MERCHANT",
        "SHULKER_BOX" to "SHULKER_BOX",
        "SMITHING_TABLE" to "SMITHING_TABLE",
        "SMOKER" to "FURNACE",
        "STONECUTTER" to "STONECUTTER",
        "VILLAGER_TRADE" to "MERCHANT",
    )

    /** Chest-shaped types: the container accepts any height, so the entry declares it. */
    private val SIZEABLE = setOf("CHEST", "CUSTOM")

    /**
     * @param explicitContainerType value of the entry's `containerType` field, when it has one
     * @param guiType value of the entry's `guiType` field
     * @param size declared slot count, as written in `size` (`"54"` and `"SIZE_54"` both occur)
     * @param inventoryRows declared row count, as written in `inventoryRows`
     */
    fun resolve(
        explicitContainerType: String?,
        guiType: String?,
        size: String? = null,
        inventoryRows: Int? = null,
    ): String {
        if (!explicitContainerType.isNullOrBlank()) return explicitContainerType
        if (guiType.isNullOrBlank()) return DEFAULT

        FIXED_CONTAINERS[guiType]?.let { return it }
        if (guiType !in SIZEABLE) return DEFAULT

        return chestOf(rowsOf(size, inventoryRows))
    }

    private fun rowsOf(size: String?, inventoryRows: Int?): Int {
        inventoryRows?.let { return it }
        val slots = size?.filter { it.isDigit() }?.toIntOrNull() ?: return MAX_ROWS
        return (slots + SLOTS_PER_ROW - 1) / SLOTS_PER_ROW
    }

    private fun chestOf(rows: Int): String = "CHEST_${rows.coerceIn(1, MAX_ROWS)}_ROW"
}
