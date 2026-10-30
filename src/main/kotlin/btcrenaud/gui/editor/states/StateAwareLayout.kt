package btcrenaud.gui.editor.states

import btcrenaud.gui.api.CompositeLayout
import btcrenaud.gui.api.FrameLayout
import btcrenaud.gui.api.GuiSlot
import btcrenaud.gui.api.GuiText
import btcrenaud.gui.api.MenuLayout
import btcrenaud.gui.api.PaginatedLayout
import btcrenaud.gui.api.ScrollableLayout
import btcrenaud.gui.api.Viewport
import btcrenaud.gui.services.MenuSessionService
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta

/**
 * Wraps a [MenuLayout] with state-based visual overrides.
 *
 * At render time, resolves the active state for the player and applies
 * layer overrides (visibility, texture, text, color, etc.) before
 * returning the slot list.
 *
 * [menuId] is kept for source compatibility; the rules no longer read it. [entryId] names the menu in
 * the warnings of the evaluator.
 */
class StateAwareLayout(
    @Suppress("unused") private val menuId: String,
    private val entryId: String,
    private val states: Map<String, MenuStateDefinition>,
    private val baseLayout: MenuLayout
) : MenuLayout {

    private val evaluator = StateEvaluator()
    override val id: String? get() = baseLayout.id
    override val virtualWidth: Int get() = baseLayout.virtualWidth
    override val virtualHeight: Int get() = baseLayout.virtualHeight

    /** Expose the wrapped layout so focus/scroll resolution traverses this wrapper. */
    override val innerLayout: MenuLayout get() = baseLayout

    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        // `gui:state <id>` forces a state for the session, bypassing conditions.
        val activeState = session.forcedStateId?.let { states[it] }
            ?: evaluator.resolveActiveState(states, session.player, entryId)
        val activeSubStates = activeState?.let { evaluator.resolveActiveSubStates(it, session.player, entryId) }.orEmpty()

        // Collect all overrides: every ancestor first, then state, then sub-states.
        // The old implementation only copied the immediate parent, so a three-level
        // state tree silently lost the root's visual contract.
        val stateChain = activeState?.let { stateChain(states, it) }.orEmpty()
        val layoutOverrides = mergedLayoutOverrides(stateChain)
        // BEFORE the base render: a paginated grid reads its page during that render.
        applyPageOnEntry(session, activeState?.id, layoutOverrides.activePage)

        val baseSlots = baseLayout.getSlots(session, viewport)
        if (activeState == null) return baseSlots

        val allOverrides = mergedLayerOverrides(stateChain, activeSubStates)

        if (allOverrides.isEmpty() && layoutOverrides.visibleSlots == null && layoutOverrides.hiddenSlots == null) {
            return baseSlots
        }

        val visible = layoutOverrides.visibleSlots?.toSet()
        val hidden = layoutOverrides.hiddenSlots?.toSet().orEmpty()

        // Apply layout visibility and coordinate-keyed slot overrides. A key like
        // `3:2` is unambiguous in the virtual layout space and is also usable by
        // the web editor without exposing serialized JSON.
        return baseSlots
            .filter { slot ->
                val index = slot.x + slot.y * virtualWidth
                (visible == null || index in visible) && index !in hidden
            }
            .map { slot -> applyOverrides(slot, allOverrides, session.player) }
    }

    /**
     * The page of a state is forced on every paginated grid of the menu, on ENTERING the state only:
     * rewritten at every render, it nailed the navigation to that page.
     */
    private fun applyPageOnEntry(session: MenuSessionService.ActiveSession, stateId: String?, page: Int?) {
        val bearer = stateId?.takeIf { page != null }
        val entering = pageOnStateEntry(bearer, page, session.pageStateAppliedFor)
        session.pageStateAppliedFor = bearer
        entering ?: return
        paginatedIds(baseLayout).forEach { session.pageStates[it] = entering }
    }

    private fun applyOverrides(slot: GuiSlot, overrides: Map<String, LayerOverride>, viewer: Player): GuiSlot {
        val override = slotOverride(overrides, slot.x, slot.y, virtualWidth) ?: return slot
        return overridden(slot, override, { item, target -> restyle(item, override, target) }) { restyle(it, override, viewer) }
    }

    /** [base] with the content fields of [override] (material, amount, model, name, lore); [base] itself when it has no meta. */
    private fun restyle(base: ItemStack, override: LayerOverride, viewer: Player): ItemStack {
        val item = base.clone()
        override.material?.let { item.type = it }
        override.amount?.coerceIn(1, item.maxStackSize)?.let { item.amount = it }

        val meta: ItemMeta = item.itemMeta ?: return base

        // Apply custom model data for texture swap
        (override.customModelData?.toString() ?: override.src)?.let { source ->
            source.toIntOrNull()?.let { cmd ->
                @Suppress("DEPRECATION")
                meta.setCustomModelData(cmd)
            }
        }

        // Apply display name override
        override.text?.let { text ->
            meta.displayName(resolveItemText(text, viewer))
        }

        override.lore?.map { resolveItemText(it, viewer) }?.let { lore -> meta.lore(lore) }

        // A colour is meaningful when a state also supplies replacement text;
        // otherwise keep the existing item name instead of replacing it with an
        // empty component.
        if (override.color != null && override.text != null) {
            meta.displayName(resolveItemText("<color:${override.color}>${override.text}</color>", viewer))
        }

        item.itemMeta = meta
        return item
    }

    /** Same path as the name and lore of a slot: the player's placeholders, italic removed. */
    private fun resolveItemText(text: String, viewer: Player): Component =
        runCatching { GuiText.item(text, viewer) }.getOrDefault(Component.text(text))

    companion object {
        /**
         * [slot] under [override]: moved, hidden, or its item restyled: the item of the moment by [restyleNow], and
         * every item its provider draws later by [restyleFor], with the viewer of that render. The render paints a
         * slot from its `itemProvider` when it has one (every slot parsed from an entry does, so names and lore
         * refresh): restyling the item of the moment alone was painted over at once.
         */
        internal fun overridden(
            slot: GuiSlot,
            override: LayerOverride,
            restyleFor: (ItemStack, Player) -> ItemStack,
            restyleNow: (ItemStack) -> ItemStack,
        ): GuiSlot {
            if (override.visible == false) return slot.copy(item = ItemStack(Material.AIR), itemProvider = null)
            return slot.copy(
                x = override.x?.toInt() ?: slot.x,
                y = override.y?.toInt() ?: slot.y,
                item = restyleNow(slot.item),
                itemProvider = restyled(slot.itemProvider, restyleFor),
            )
        }

        /** [provider] followed by [restyle]; generic so that the lambda carries no null check on the viewer. */
        private fun <V> restyled(provider: ((V) -> ItemStack)?, restyle: (ItemStack, V) -> ItemStack): ((V) -> ItemStack)? =
            provider?.let { draw -> { viewer -> restyle(draw(viewer), viewer) } }

        /** Inheritance chain of [state], root first; a cycle is cut. */
        internal fun stateChain(states: Map<String, MenuStateDefinition>, state: MenuStateDefinition): List<MenuStateDefinition> {
            val chain = mutableListOf<MenuStateDefinition>()
            val seen = mutableSetOf<String>()
            var current: MenuStateDefinition? = state
            while (current != null && seen.add(current.id)) {
                chain += current
                current = current.parentId?.let { states[it] }
            }
            return chain.asReversed()
        }

        /**
         * The override that applies to the slot (x, y): key `x:y`, otherwise the slot index. Any other
         * key (a decorative layer id) touches no slot: the title is compiled once, without layers.
         */
        internal fun slotOverride(overrides: Map<String, LayerOverride>, x: Int, y: Int, virtualWidth: Int): LayerOverride? =
            overrides["$x:$y"] ?: overrides[(x + y * virtualWidth).toString()]

        /** The closest to the active state wins, field by field. */
        internal fun mergedLayoutOverrides(chain: List<MenuStateDefinition>): LayoutOverrides = LayoutOverrides(
            visibleSlots = chain.asReversed().firstNotNullOfOrNull { it.layoutOverrides.visibleSlots },
            hiddenSlots = chain.asReversed().firstNotNullOfOrNull { it.layoutOverrides.hiddenSlots },
            activePage = chain.asReversed().firstNotNullOfOrNull { it.layoutOverrides.activePage },
        )

        /** Ancestors, then the state, then its active sub-states: a later override replaces the whole entry of its key. */
        internal fun mergedLayerOverrides(
            chain: List<MenuStateDefinition>,
            subStates: List<SubStateDefinition>,
        ): Map<String, LayerOverride> =
            (chain.map { it.layerOverrides } + subStates.map { it.layerOverrides }).fold(emptyMap()) { acc, next -> acc + next }

        /**
         * The page to force now, or `null`. [stateId] is the active state that carries a page,
         * [appliedFor] the one whose page was already forced in this session.
         */
        internal fun pageOnStateEntry(stateId: String?, page: Int?, appliedFor: String?): Int? =
            if (stateId == null || page == null || page < 0 || stateId == appliedFor) null else page

        /** The ids of every paginated grid of the tree, in walking order. */
        internal fun paginatedIds(layout: MenuLayout): List<String> {
            val own = listOfNotNull(layout.id?.takeIf { layout is PaginatedLayout })
            val nested = when (layout) {
                is CompositeLayout -> layout.children.flatMap(::paginatedIds)
                is FrameLayout -> layout.frames.flatMap { paginatedIds(it.layout) }
                is ScrollableLayout -> paginatedIds(layout.layout)
                else -> layout.innerLayout?.let(::paginatedIds).orEmpty()
            }
            return own + nested
        }
    }
}
