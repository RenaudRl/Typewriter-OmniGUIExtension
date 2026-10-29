package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.viewport.ViewportTitle
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver

/**
 * The MiniMessage resolvers every GUI text (title, item name and lore, book page) is parsed with.
 *
 * - `<shift:N>`: the internal `gui:space` font ([GuiTagResolvers.shift]), whatever pack plugin is installed.
 * - `<gui_line>`: measures its content, glyphs of the pack plugins included (see [registry]). Without an
 *   alphabet in memory it leaves its content on the title line.
 * - `<gui_viewport:KEY>`: the frame of a scrolling viewport ([ViewportTitle]).
 *
 * CraftEngine's own `<shift>` and `<image>` tags are not used: its tag classes extend a TagResolver that
 * CraftEngine relocated (`net.momirealms.craftengine.libraries.message.tag.resolver`, read with javap in
 * craft-engine-paper-plugin-26.9), which is not Adventure's, so they cannot be handed to MiniMessage here.
 * The glyphs of CraftEngine reach a title through [registry] instead, filled by its adapter.
 *
 * One list, so the compiler of a title and [btcrenaud.gui.api.GuiText] can never disagree on a tag.
 */
object GuiTitleTags {

    /**
     * The pack providers whose glyphs `<gui_line>` measures: an image or a shift of the pack placed
     * in a line advances by its own width, which the alphabet cannot know. Pack providers register
     * here; while none does, such a glyph is measured as a missing character.
     */
    val registry = ResourcePackRegistry()

    /** Always false: CraftEngine's tags were never reachable from here, see the class documentation. */
    @Deprecated("CraftEngine's tags cannot be used as MiniMessage resolvers; this is always false.", ReplaceWith("false"))
    fun usesCraftEngine(): Boolean = false

    fun resolvers(): List<TagResolver> =
        listOf(GuiTagResolvers.shift()) + GuiTagResolvers.line(registry) + ViewportTitle.resolver()
}
