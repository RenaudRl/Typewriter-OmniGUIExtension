package btcrenaud.gui.api

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player
import btcrenaud.gui.GuiType
import btcrenaud.gui.InventorySize
import btcrenaud.gui.services.MenuSessionService
import btcrenaud.gui.InputData
import btcrenaud.gui.StorageSlotData

import com.typewritermc.engine.paper.utils.Sound
import com.typewritermc.core.extension.annotations.Help

data class MenuDefinition(
    @Help("Unique identifier for this menu definition.")
    val id: String,
    @Help("Type of the GUI inventory (e.g., CHEST, ANVIL, CUSTOM).")
    val type: GuiType,
    @Help("Title displayed to the player. Supports MiniMessage formatting.")
    val title: net.kyori.adventure.text.Component? = null,
    @Help("Raw MiniMessage title string, re-parsed at render time so pack glyph tags resolve.")
    val rawTitle: String? = null,
    @Help("Size of the inventory (if type is CUSTOM). Must be a multiple of 9.")
    val size: InventorySize? = null,
    @Help("Modular layout structure defining the contents of the GUI.")
    val layout: MenuLayout = EmptyLayout,
    @Help("Audio configuration for lifecycle events (Open, Close, Click, Scroll).")
    val audio: MenuAudioConfig = MenuAudioConfig(),
    @Help("Id of the view currently rendered, when the source entry declares views.")
    val activeViewId: String? = null,
    @Help("Resolved breadcrumb of the active view, outermost segment first.")
    val breadcrumb: List<String> = emptyList(),
    @Transient
    val viewSwitcher: ((Player, String) -> Unit)? = null
) {
    /**
     * Renders the player's own 36 slots as four extra menu rows.
     *
     * Purely visual: the projection is client-side only (see
     * [btcrenaud.gui.inventory.ExtendedInventoryPacketService]) and the real inventory is never
     * written to. Set after construction rather than as a constructor parameter because the
     * decision depends on the resolved root layout, which is only known once inheritance has run.
     */
    var extendToPlayerInventory: Boolean = false

    /**
     * How the auto-refresh of this menu follows its title; null = it does not (items are repainted through
     * their providers, the title is read at opening only). A title carrying a `<gui_viewport>` is followed
     * whatever this says ([btcrenaud.gui.services.TitleCompiler.followsTitle]).
     *
     * WARNING: a body property, like [extendToPlayerInventory], so the public constructor keeps its JVM
     * signature (extensions compiled against it keep loading). `copy()` does NOT carry it: whoever copies
     * a definition of an auto-refreshing menu must set it again. Nothing in this extension copies one.
     */
    internal var titleFollow: TitleFollow? = null

    internal val followsTitle: Boolean get() = titleFollow != null

    internal val rebuild: (() -> MenuDefinition)? get() = titleFollow?.rebuild

    /**
     * Minimum ticks between two title resends of an auto-refresh repaint. Independent of [titleFollow]: a
     * title carrying `<gui_viewport>` is resent by the auto-refresh even when the menu does not follow its
     * title, and a variable placeholder in it would otherwise be resent every tick. 0 = no pacing.
     */
    internal var titleResendMinTicks: Long = 0
}

/**
 * The auto-refresh of a menu that follows its title: [rebuild] builds the definition again for the same
 * player, so names, lore and placeholders (a timer in the title) are re-resolved at each refresh, and a
 * changed title is resent at most every [minTicks] ticks.
 */
internal class TitleFollow(val minTicks: Long, val rebuild: () -> MenuDefinition) {
    companion object {
        /**
         * The plan of an `open_gui` entry: only an auto-refreshing menu ([autoRefreshTicks] above 0) whose
         * `autoRefreshTitle` is on follows its title. Otherwise null, and the menu keeps the older refresh
         * path, with no rebuild.
         */
        fun plan(autoRefreshTicks: Long, autoRefreshTitle: Boolean, minTicks: Long, rebuild: () -> MenuDefinition): TitleFollow? =
            if (autoRefreshTicks > 0 && autoRefreshTitle) TitleFollow(minTicks, rebuild) else null

        /**
         * The pacing of an auto-refresh repaint: [minTicks] for any auto-refreshing menu ([autoRefreshTicks]
         * above 0), whether or not it follows its title; 0 for a menu that does not auto-refresh.
         */
        fun pacingTicks(autoRefreshTicks: Long, minTicks: Long): Long = if (autoRefreshTicks > 0) minTicks else 0
    }
}
data class MenuAudioConfig(
    @Help("Sound played when the GUI is opened.")
    val onOpen: Sound? = null,
    @Help("Sound played when the GUI is closed.")
    val onClose: Sound? = null,
    @Help("Sound played when the GUI is scrolled.")
    val onScroll: Sound? = null,
    @Help("Sound played when an item is clicked.")
    val onClick: Sound? = null
) {
    /**
     * This config with every sound it leaves empty taken from [defaults] (the `gui_settings`
     * `audioDefaults`). A sound set here always wins; the fallback is per sound, not all or nothing.
     */
    fun orElse(defaults: MenuAudioConfig): MenuAudioConfig {
        val merged = SoundSet(onOpen, onClose, onScroll, onClick)
            .orElse(SoundSet(defaults.onOpen, defaults.onClose, defaults.onScroll, defaults.onClick))
        return MenuAudioConfig(merged.onOpen, merged.onClose, merged.onScroll, merged.onClick)
    }
}

/**
 * The four sound slots of a menu, generic over the sound type so the fallback rule is
 * unit-testable without the engine.
 */
internal data class SoundSet<T : Any>(val onOpen: T?, val onClose: T?, val onScroll: T?, val onClick: T?) {
    /** Each slot left empty here is taken from [defaults]; a slot set here is kept. */
    fun orElse(defaults: SoundSet<T>) = SoundSet(
        onOpen = onOpen ?: defaults.onOpen,
        onClose = onClose ?: defaults.onClose,
        onScroll = onScroll ?: defaults.onScroll,
        onClick = onClick ?: defaults.onClick,
    )
}

interface MenuLayout {
    val id: String? get() = null
    fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot>
    
    val virtualWidth: Int get() = 9
    val virtualHeight: Int get() = 6

    /**
     * Optional inner layout for wrapper/decorator layouts.
     * When non-null, the session service traverses into it during layout state
     * initialization and scroll resolution. Wrapper layouts (e.g. dungeon button
     * resolvers, augmented layouts) should override this so their inner structure
     * is visible to the scroll/pagination system.
     */
    val innerLayout: MenuLayout? get() = null
}

object EmptyLayout : MenuLayout {
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> = emptyList()
}

/**
 * A simple grid-based layout.
 */
class SimpleLayout(
    val slots: List<GuiSlot>,
    override val id: String? = null,
    override val virtualWidth: Int = 9,
    override val virtualHeight: Int = 6
) : MenuLayout {
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> = slots
}

/**
 * A layout composed of static elements and a scrollable viewport.
 */
class CompositeLayout(
    val children: List<MenuLayout> = emptyList(),
    override val virtualWidth: Int = 9,
    override val virtualHeight: Int = 6,
    override val id: String? = null
) : MenuLayout {
    
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        return children.flatMap { it.getSlots(session, viewport) }
    }
}

/**
 * A layout wrapper that clips children to the viewport.
 */
class ScrollableLayout(
    val layout: MenuLayout,
    override val id: String? = null,
    override val virtualWidth: Int = layout.virtualWidth,
    override val virtualHeight: Int = layout.virtualHeight,
    val upSlot: GuiSlot? = null,
    val downSlot: GuiSlot? = null,
    val leftSlot: GuiSlot? = null,
    val rightSlot: GuiSlot? = null
) : MenuLayout {
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        val subViewport = id?.let { session.subViewports[it] } ?: viewport
        // Request slots in virtual space (unclipped by this wrapper, but clipped by parent if needed)
        // We pass the subViewport to the inner layout so it can optimize its lookup
        val filtered = layout.getSlots(session, subViewport).filter { slot ->
            slot.x >= subViewport.x && slot.x < subViewport.x + subViewport.width &&
            slot.y >= subViewport.y && slot.y < subViewport.y + subViewport.height
        }.map { slot ->
            // Remap to relative coordinates (0..width, 0..height)
            slot.copy(x = slot.x - subViewport.x, y = slot.y - subViewport.y)
        }

        val nav = mutableListOf<GuiSlot>()
        val vw = virtualWidth
        val vh = virtualHeight
        
        // Buttons are always shown if their corresponding scroll direction is available
        if (subViewport.y > 0) upSlot?.let { nav.add(it) }
        if (subViewport.y < vh - subViewport.height) downSlot?.let { nav.add(it) }
        if (subViewport.x > 0) leftSlot?.let { nav.add(it) }
        if (subViewport.x < vw - subViewport.width) rightSlot?.let { nav.add(it) }

        // A default arrow takes the cell of this layout's own content: it would otherwise
        // yield to it (see SlotOverlay.collapse) and be absent whenever the content fills the menu.
        val arrows = nav.filter { it.tag == SlotOverlay.DEFAULT_ARROW_TAG }
        return SlotOverlay.dropCoveredBy(filtered, arrows, { it.x }, { it.y }) + nav
    }
}

/**
 * A layout that supports multiple discrete pages.
 *
 * Nav slots are dynamic by construction — [nextSlot]/[prevSlot] only appear when there is
 * somewhere to go, and [indicatorSlot] only appears when there is more than one page, so no
 * consumer has to hand-roll that bounds check for its own pagination.
 */
class PaginatedLayout(
    val pages: List<List<GuiSlot>>,
    val nextSlot: GuiSlot? = null,
    val prevSlot: GuiSlot? = null,
    val backSlot: GuiSlot? = null,
    val indicatorSlot: GuiSlot? = null,
    override val id: String? = null,
    override val virtualWidth: Int = 9,
    override val virtualHeight: Int = 6
) : MenuLayout {
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        val currentPage = id?.let { session.pageStates[it] } ?: 0
        val currentSlots = pages.getOrNull(currentPage) ?: emptyList()
        val nav = mutableListOf<GuiSlot>()
        if (currentPage > 0) prevSlot?.let { nav.add(it) }
        backSlot?.let { nav.add(it) }
        if (currentPage < pages.size - 1) nextSlot?.let { nav.add(it) }
        if (pages.size > 1) indicatorSlot?.let { nav.add(it.withPageIndicator(currentPage, pages.size)) }
        return currentSlots + nav
    }
}

/**
 * Rewrites `{page}`/`{total_pages}`/`{page_indicator}`/... tokens (see [PageIndicator]) on an
 * already-built slot's display name and lore. The slot is built once at parse time like every
 * other nav button; only the indicator needs its text refreshed per render, since the page count
 * is only known once the menu is open. Substituting on the serialized MiniMessage string avoids
 * threading raw templates through the whole parse pipeline.
 */
private fun GuiSlot.withPageIndicator(currentPageZeroIndexed: Int, totalPages: Int): GuiSlot {
    val mm = MiniMessage.miniMessage()
    val stack = item.clone()
    val meta = stack.itemMeta ?: return this
    meta.displayName()?.let { comp ->
        val raw = mm.serialize(comp)
        val replaced = PageIndicator.apply(raw, currentPageZeroIndexed, totalPages)
        if (replaced != raw) meta.displayName(mm.deserialize(replaced).decoration(TextDecoration.ITALIC, false))
    }
    meta.lore()?.let { lore ->
        val rawLines = lore.map { mm.serialize(it) }
        val replacedLines = PageIndicator.apply(rawLines, currentPageZeroIndexed, totalPages)
        if (replacedLines != rawLines) {
            meta.lore(replacedLines.map { mm.deserialize(it).decoration(TextDecoration.ITALIC, false) })
        }
    }
    stack.itemMeta = meta
    return copy(item = stack)
}

/**
 * A layout composed of multiple independent frames (panes).
 */
class FrameLayout(
    val frames: List<MenuFrame>,
    override val id: String? = null,
    override val virtualWidth: Int = 9,
    override val virtualHeight: Int = 6
) : MenuLayout {
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        return frames.flatMap { frame ->
            // Pass a viewport matching the frame's bounds to the inner layout
            // This ensures children calculate their visibility based on the frame dimensions
            val frameViewport = Viewport(width = frame.width, height = frame.height)
            frame.layout.getSlots(session, frameViewport).map { slot ->
                // Offset the relative slots by the frame position
                slot.copy(x = slot.x + frame.x, y = slot.y + frame.y)
            }
        }
    }
}

/**
 * A rectangular frame within a FrameLayout. Each frame must have a unique [id] within
 * its parent FrameLayout to avoid ambiguity during layout resolution and session tracking.
 */
data class MenuFrame(
    val id: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val layout: MenuLayout
)

/**
 * A slider component for selecting a value in a range.
 */
class SliderComponent(
    val x: Int,
    val y: Int,
    val length: Int,
    val horizontal: Boolean = true,
    @Volatile var value: Double = 0.0,
    val trackItem: org.bukkit.inventory.ItemStack,
    val thumbItem: org.bukkit.inventory.ItemStack,
    val onUpdate: (Double) -> Unit,
    override val id: String? = null
) : MenuLayout {
    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        val thumbPos = (value * (length - 1)).toInt()
        return (0 until length).map { i ->
            val isThumb = i == thumbPos
            val slotX = x + (if (horizontal) i else 0)
            val slotY = y + (if (horizontal) 0 else i)
            GuiSlot(
                x = slotX,
                y = slotY,
                item = if (isThumb) thumbItem else trackItem,
                allowPickup = false,
                commands = listOf("gui:slider_set $i")
            )
        }
    }
}

/**
 * A layout that automatically paginates a sequence of items.
 */
class IteratorLayout<T>(
    val items: Iterable<T>,
    val slots: List<Int>, // Physical indices to fill
    override val id: String? = null,
    val mapper: (T) -> GuiSlot
) : MenuLayout {
    private val pageSize = slots.size
    
    constructor(
        items: Iterable<T>,
        startX: Int, startY: Int, endX: Int, endY: Int,
        id: String? = null,
        mapper: (T) -> GuiSlot
    ) : this(
        items = items,
        slots = (startY..endY).flatMap { y -> (startX..endX).map { x -> x + y * 9 } },
        mapper = mapper,
        id = id
    )

    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        val currentPage = id?.let { session.pageStates[it] } ?: 0
        val list = items.toList()
        val start = (currentPage * pageSize).coerceIn(0, list.size)
        val end = (start + pageSize).coerceAtMost(list.size)
        if (start >= list.size) return emptyList()
        
        return list.subList(start, end).mapIndexed { i, item ->
            val physicalIndex = slots[i]
            val slot = mapper(item)
            // Override position to match the slot index
            slot.copy(x = physicalIndex % 9, y = physicalIndex / 9)
        }
    }
    
    override val virtualWidth: Int get() = 9
    override val virtualHeight: Int get() = ((items.count() + 8) / 9)
}

data class Viewport(
    @Help("Horizontal scroll offset.")
    val x: Int = 0,
    @Help("Vertical scroll offset.")
    val y: Int = 0,
    @Help("Width of the visible area in slots.")
    val width: Int = 9,
    @Help("Height of the visible area in slots.")
    val height: Int = 6
)

/**
 * Represents a slot in the GUI.
 */
open class GuiSlot(
    @Help("Horizontal coordinate in the layout (virtual X).")
    val x: Int,
    @Help("Vertical coordinate in the layout (virtual Y).")
    val y: Int,
    @Help("The Bukkit ItemStack to display in this slot.")
    val item: org.bukkit.inventory.ItemStack,
    @Help("Whether players can pick up this item from the GUI.")
    val allowPickup: Boolean = false,
    @Help("If true, this is a display-only item: clicks may run interactions, but the item cannot be moved or copied.")
    val isGhost: Boolean = false,
    @Help("Commands executed when this slot is interacted with.")
    val commands: List<String> = emptyList(),
    @Help("Triggers (Entry References) executed when this slot is clicked.")
    val triggers: List<com.typewritermc.core.entries.Ref<com.typewritermc.engine.paper.entry.TriggerableEntry>> = emptyList(),
    @Help("Modifiers applied to the player when this slot is clicked.")
    val modifiers: List<com.typewritermc.engine.paper.entry.Modifier> = emptyList(),
    @Help("Advanced interaction mapping (e.g., RIGHT_CLICK, MOVE_UP, JUMP).")
    val interactions: Map<InteractionType, GuiSlotInteraction> = emptyMap(),
    @Help("Input dialog configuration for this slot (if clicking opens a prompt).")
    val input: InputData? = null,
    @Help("Storage configuration for this slot (if clicking opens a persistent storage slot).")
    val storage: StorageSlotData? = null,
    @Help("Animation configuration for smooth slot movement (Tweening).")
    val animation: SlotAnimation? = null,
    @Help("Cooldown in ticks before this slot can be interacted with again.")
    val cooldownTicks: Long = 0,
    @Help("Optional tag for identifying special slots (e.g., dungeon buttons).")
    val tag: String? = null,
    /**
     * Programmatic click callback for widgets built via the Kotlin DSL (toggle,
     * tabs...). Not serialized; fires in addition to commands/triggers on any click.
     */
    @Transient
    val onClick: ((org.bukkit.entity.Player, InteractionType) -> Unit)? = null,
    /**
     * Rebuilds this slot's item at render time, so a name or lore holding a placeholder,
     * a countdown or a live counter actually changes on screen.
     *
     * A layout's slots are parsed ONCE and [SimpleLayout.getSlots] hands back that same list on
     * every render, items included — so without this hook `autoRefreshTicks` re-drew frozen
     * stacks and nothing ever updated. Left null for slots whose visual cannot change: the
     * provider runs on every render, for every slot that has one.
     */
    @Transient
    val itemProvider: ((org.bukkit.entity.Player) -> org.bukkit.inventory.ItemStack)? = null,
    /**
     * Opt-in to having whatever still sits in this cell handed back when the menu closes
     * (see [CloseDeliveryPlan]). `null` = the cell is erased with the menu, as before. Never acted
     * on for a cell the player cannot take from.
     */
    @Transient
    val closeDelivery: CloseDelivery? = null
) {
    open fun copy(
        x: Int = this.x,
        y: Int = this.y,
        item: org.bukkit.inventory.ItemStack = this.item,
        allowPickup: Boolean = this.allowPickup,
        isGhost: Boolean = this.isGhost,
        commands: List<String> = this.commands,
        triggers: List<com.typewritermc.core.entries.Ref<com.typewritermc.engine.paper.entry.TriggerableEntry>> = this.triggers,
        modifiers: List<com.typewritermc.engine.paper.entry.Modifier> = this.modifiers,
        interactions: Map<InteractionType, GuiSlotInteraction> = this.interactions,
        input: InputData? = this.input,
        storage: StorageSlotData? = this.storage,
        animation: SlotAnimation? = this.animation,
        cooldownTicks: Long = this.cooldownTicks,
        tag: String? = this.tag,
        onClick: ((org.bukkit.entity.Player, InteractionType) -> Unit)? = this.onClick,
        itemProvider: ((org.bukkit.entity.Player) -> org.bukkit.inventory.ItemStack)? = this.itemProvider,
        closeDelivery: CloseDelivery? = this.closeDelivery
    ) = GuiSlot(x, y, item, allowPickup, isGhost, commands, triggers, modifiers, interactions, input, storage, animation, cooldownTicks, tag, onClick, itemProvider, closeDelivery)
}

data class SlotAnimation(
    @Help("Target X coordinate for the animation.")
    val targetX: Int,
    @Help("Target Y coordinate for the animation.")
    val targetY: Int,
    @Help("Duration of the animation in milliseconds.")
    val duration: Long,
    @Help("Easing function name (e.g., 'linear', 'ease_in', 'ease_out').")
    val easing: String = "linear"
)

/**
 * Bundles commands and triggers for a specific interaction type on a slot.
 * Replaces the plain List<String> in [GuiSlot.interactions] to allow trigger references
 * to flow from [btcrenaud.gui.InteractionData] into the API layer.
 */
data class GuiSlotInteraction(
    @Help("Commands executed for this interaction.")
    val commands: List<String> = emptyList(),
    @Help("Triggers executed for this interaction.")
    val triggers: List<com.typewritermc.core.entries.Ref<com.typewritermc.engine.paper.entry.TriggerableEntry>> = emptyList()
)

enum class InteractionType {
    LEFT_CLICK,
    RIGHT_CLICK,
    SHIFT_LEFT_CLICK,
    SHIFT_RIGHT_CLICK,
    MIDDLE_CLICK,
    DOUBLE_CLICK,
    NUMBER_KEY_1,
    NUMBER_KEY_2,
    NUMBER_KEY_3,
    NUMBER_KEY_4,
    NUMBER_KEY_5,
    NUMBER_KEY_6,
    NUMBER_KEY_7,
    NUMBER_KEY_8,
    NUMBER_KEY_9,
    DROP,
    DROP_ALL,
    SWAP_OFFHAND,
    
    // Advanced WASD/Key Inputs (via Vehicle Mount)
    MOVE_UP,
    MOVE_DOWN,
    MOVE_LEFT,
    MOVE_RIGHT,
    JUMP,
    SNEAK,
    SPRINT,
    
    // Scroll Inputs (via Held Item Change)
    SCROLL_UP,
    SCROLL_DOWN;

    companion object {
        /**
         * Uses if-else instead of when() to avoid generating $$WhenMappings synthetic
         * classes that are invisible to Paper's ClassLoader during event dispatch.
         */
        fun fromBukkit(click: org.bukkit.event.inventory.ClickType): InteractionType? {
            if (click == org.bukkit.event.inventory.ClickType.LEFT) return LEFT_CLICK
            if (click == org.bukkit.event.inventory.ClickType.RIGHT) return RIGHT_CLICK
            if (click == org.bukkit.event.inventory.ClickType.SHIFT_LEFT) return SHIFT_LEFT_CLICK
            if (click == org.bukkit.event.inventory.ClickType.SHIFT_RIGHT) return SHIFT_RIGHT_CLICK
            if (click == org.bukkit.event.inventory.ClickType.MIDDLE) return MIDDLE_CLICK
            if (click == org.bukkit.event.inventory.ClickType.DOUBLE_CLICK) return DOUBLE_CLICK
            if (click == org.bukkit.event.inventory.ClickType.DROP) return DROP
            if (click == org.bukkit.event.inventory.ClickType.CONTROL_DROP) return DROP_ALL
            if (click == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND) return SWAP_OFFHAND
            if (click == org.bukkit.event.inventory.ClickType.NUMBER_KEY) return null // Handled separately
            return null
        }
        
        /**
         * Uses if-else instead of when() to avoid generating $$WhenMappings synthetic
         * classes that are invisible to Paper's ClassLoader during event dispatch.
         */
        fun fromNumberKey(index: Int): InteractionType? {
            if (index == 0) return NUMBER_KEY_1
            if (index == 1) return NUMBER_KEY_2
            if (index == 2) return NUMBER_KEY_3
            if (index == 3) return NUMBER_KEY_4
            if (index == 4) return NUMBER_KEY_5
            if (index == 5) return NUMBER_KEY_6
            if (index == 6) return NUMBER_KEY_7
            if (index == 7) return NUMBER_KEY_8
            if (index == 8) return NUMBER_KEY_9
            return null
        }
    }
}
