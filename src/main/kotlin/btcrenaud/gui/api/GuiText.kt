package btcrenaud.gui.api

import btcrenaud.gui.resourcepack.font.GuiLineSpec
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import com.typewritermc.engine.paper.extensions.placeholderapi.parsePlaceholders
import com.typewritermc.engine.paper.utils.asMiniWithResolvers
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.pointer.Pointered
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player

/**
 * The one path by which a menu text (title, name, lore, book page) becomes a component.
 *
 * It parses the author's TEMPLATE in one pass, for the player looking at it: MiniMessage tags,
 * PlaceholderAPI placeholders, `<shift:N>` and `<gui_line>` together.
 *
 * A PlaceholderAPI value is inserted as a COMPONENT, never read again as MiniMessage: a guild or
 * profile name such as `<shift:-500>` cannot shift a whole title. Legacy `§` and `&` codes and
 * hex colours in a value are honoured ([legacyValue]). A placeholder that sits inside a tag argument (`<color:%x%>`) has to be a plain string,
 * so it is replaced textually there.
 */
object GuiText {

    /** Title, book page: the template as is. */
    fun parse(template: String, viewer: Pointered?): Component = parseWith(template, viewer, emptyList())

    /** [parse] with [extra] resolvers (internal tokens whose values must stay literal, see `LeaderboardText`). */
    internal fun parseWith(template: String, viewer: Pointered?, extra: List<TagResolver>): Component {
        val player = viewer as? Player
        val audience = viewer as? Audience
        return parse(template, player?.let { p -> { token: String -> token.parsePlaceholders(p) } }) { body, resolvers ->
            val all = (resolvers.toList() + extra).toTypedArray()
            if (audience != null) body.asMiniWithResolvers(audience, *all) else body.asMiniWithResolvers(*all)
        }
    }

    /**
     * [parse] with the placeholder value ([valueOf], `null` = no player, template untouched) and the
     * MiniMessage render ([render], the engine in game) given, so the rule runs without a server.
     */
    internal fun parse(
        template: String,
        valueOf: ((String) -> String)?,
        render: (String, Array<TagResolver>) -> Component,
    ): Component {
        val extra = mutableListOf<TagResolver>()
        val body = if (valueOf == null) template else substitutePlaceholders(template, extra, valueOf)
        return render(body, (resolvers() + extra).toTypedArray())
    }

    /**
     * Item name and lore. Minecraft forces italic on custom item text; it is removed at the root,
     * and an author who wants it writes `<italic>`, which wins.
     */
    fun item(template: String, viewer: Pointered?): Component =
        parse(template, viewer).decoration(TextDecoration.ITALIC, false)

    /**
     * "Will [name] be interpreted by [parse]?" — so validation flags a tag the player would read
     * as plain text (typo in a placeholder, missing extension).
     *
     * Same set as the engine's parser: standard tags EXCEPT `newline`/`br`, which it disables;
     * its two own tags; `<shift>`/`<gui_line>`/`<gui_viewport>`.
     */
    fun isKnownTag(name: String): Boolean {
        val key = name.lowercase()
        if (key in ENGINE_DISABLED) return false
        if (key in ENGINE_TAGS) return true
        if (StandardTags.defaults().has(key)) return true
        return resolvers().any { it.has(key) }
    }

    /**
     * Registered placeholder (variable value), as opposed to a formatting tag. OmniGUI cannot list
     * PlaceholderAPI identifiers without a player, so no name is a placeholder here: validation
     * leaves the `%...%` tokens to PlaceholderAPI.
     */
    fun isPlaceholder(name: String): Boolean = false

    private val ENGINE_DISABLED = setOf("newline", "br")

    /** Engine tags, plus `<gui_line>`: recognising it depends on no registry. */
    private val ENGINE_TAGS = setOf("confirmation_key", "line", GuiLineSpec.TAG)

    /**
     * `<shift:N>` (internal space font), `<gui_line>` (without an alphabet in memory it leaves its
     * content on the title line) and `<gui_viewport:KEY>`; see [GuiTitleTags].
     */
    fun resolvers(): List<TagResolver> = GuiTitleTags.resolvers()

    /** As wide as PlaceholderAPI's own (`%[^%]+%`, so `%some placeholder%` resolves), minus what could open or close a tag. */
    internal val PLACEHOLDER = Regex("%[^%<>\\r\\n]+%")

    /** What a value may hold where it lands in a tag argument (`<color:%x%>`): a word, a hex colour, a number. */
    private val TAG_ARGUMENT_VALUE = Regex("^[A-Za-z0-9#_.+-]*$")

    /**
     * [template] with every PlaceholderAPI token outside a tag replaced by `<gui_papi_N>`, whose
     * component is added to [into]. A token PlaceholderAPI leaves unchanged stays as is. The value of a
     * token is given by [valueOf] (PlaceholderAPI in the game), so the rule runs without a server.
     *
     * The "inside a tag" test is a heuristic: a literal `<` earlier in the text (`a < b %x%`) passes
     * for an open tag. The value then lands in the template as text, where MiniMessage would read the
     * tags it carries (`escapeTags` only knows the globally registered ones, and never escapes `>`, which
     * closes the argument). A tag argument is a plain word, so a value that is not one
     * ([TAG_ARGUMENT_VALUE]) is replaced by nothing rather than escaped.
     */
    internal fun substitutePlaceholders(
        template: String,
        into: MutableList<TagResolver>,
        valueOf: (String) -> String,
    ): String =
        PLACEHOLDER.replace(template) { match ->
            val value = valueOf(match.value)
            val insideTag = template.lastIndexOf('<', match.range.first) > template.lastIndexOf('>', match.range.first)
            when {
                value == match.value -> match.value
                insideTag -> if (TAG_ARGUMENT_VALUE.matches(value)) value else ""
                else -> {
                    val tag = "gui_papi_${into.size}"
                    into += Placeholder.component(tag, legacyValue(value))
                    "<$tag>"
                }
            }
        }

    /** `&` that opens a colour/format code or a `&#rrggbb` hex colour (`&x&r&r&g&g&b&b` is made of plain codes plus `x`). */
    private val AMPERSAND_CODE = Regex("&(?=[0-9a-fk-orxA-FK-ORX]|#[0-9a-fA-F]{6})")

    /**
     * A PlaceholderAPI value as styled text: `§` and `&` codes, `&#rrggbb`, `§#rrggbb` and `§x§r§r§g§g§b§b`.
     * An `&` that opens no code (`Fish & Chips`) stays a character. The result is a component, so its
     * text is never read as MiniMessage.
     */
    internal fun legacyValue(value: String): Component =
        LegacyComponentSerializer.legacySection().deserialize(AMPERSAND_CODE.replace(value, "§"))
}
