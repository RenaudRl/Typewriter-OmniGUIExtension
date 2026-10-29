package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.viewport.ViewportTitle
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Bukkit
import java.util.logging.Logger

/**
 * The MiniMessage resolvers every GUI text (title, item name and lore, book page) is parsed with.
 *
 * - `<shift:N>` and `<image:id>`: CraftEngine's own tags when CraftEngine is installed, which keeps
 *   existing packs rendering exactly as before; otherwise `<shift:N>` comes from the internal
 *   `gui:space` font ([GuiTagResolvers.shift]).
 * - `<gui_line>`: always ours, CraftEngine has no counterpart. Without an alphabet in memory it
 *   leaves its content on the title line.
 * - `<gui_viewport:KEY>`: the frame of a scrolling viewport ([ViewportTitle]).
 *
 * One list, so the compiler of a title and [btcrenaud.gui.api.GuiText] can never disagree on a tag.
 */
object GuiTitleTags {

    private val craftEngineResolvers: List<TagResolver> by lazy {
        try {
            val plugin = Bukkit.getPluginManager().getPlugin("CraftEngine") ?: return@lazy emptyList()
            val loader = plugin.javaClass.classLoader
            listOf("ImageTag", "ShiftTag").map { name ->
                loader.loadClass("net.momirealms.craftengine.core.plugin.text.minimessage.$name")
                    .getField("INSTANCE").get(null) as TagResolver
            }
        } catch (_: Exception) {
            Logger.getLogger("Typewriter-OmniGUIExtension").warning(
                "Failed to resolve CraftEngine tags for MiniMessage. Image/Shift tags will be unavailable. " +
                    "Ensure CraftEngine is installed and up to date."
            )
            emptyList()
        }
    }

    /**
     * The pack providers whose glyphs `<gui_line>` measures: an image or a shift of the pack placed
     * in a line advances by its own width, which the alphabet cannot know. Pack providers register
     * here; while none does, such a glyph is measured as a missing character.
     */
    val registry = ResourcePackRegistry()

    /** Whether CraftEngine's `<shift>`/`<image>` are in charge. */
    fun usesCraftEngine(): Boolean = craftEngineResolvers.isNotEmpty()

    fun resolvers(): List<TagResolver> =
        craftEngineResolvers.ifEmpty { listOf(GuiTagResolvers.shift()) } +
            GuiTagResolvers.line(registry) + ViewportTitle.resolver()
}
