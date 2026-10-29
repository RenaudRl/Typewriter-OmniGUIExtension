package btcrenaud.gui

import com.typewritermc.core.entries.Query
import com.typewritermc.core.extension.annotations.Default
import com.typewritermc.core.extension.annotations.Help
import com.typewritermc.core.extension.annotations.Max
import com.typewritermc.core.extension.annotations.Min
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor

/**
 * How the text of a menu button is coloured when its author did not pick a colour.
 *
 * One place for the default instead of a white scattered over the server and the web editor.
 * The same [textColor] colours the names of slot items used as buttons and is the colour a text layer
 * without one is checked with; [minContrast] drives the `text.contrast.low` warning raised when a text
 * layer sits on a texture too close to its colour.
 */
data class ButtonTextStyle(
    @Default("\"$DEFAULT_TEXT_COLOR\"")
    @Help(
        "Colour (#RRGGBB, #RGB or a MiniMessage colour name) of a button text whose author set no colour: text " +
            "layers of the web editor and the names of slot items used as buttons. " +
            "Pick a colour that stays readable on your button textures."
    )
    val textColor: String = DEFAULT_TEXT_COLOR,
    @Default("\"$DEFAULT_SHADOW_COLOR\"")
    @Help(
        "Shadow colour (#RRGGBB) drawn behind the name of a slot item used as a button when that name has no " +
            "colour of its own. #3F3F3F is the vanilla shadow of white text. Leave empty for no explicit shadow " +
            "(the client then draws its own)."
    )
    val shadowColor: String = DEFAULT_SHADOW_COLOR,
    @Min(1)
    @Max(21)
    @Default("4.5")
    @Help(
        "Lowest WCAG contrast ratio (1 to 21) between a text layer and the texture under it. Below it, saving " +
            "a menu raises a warning (text.contrast.low). 4.5 is the WCAG AA level for normal text; " +
            "21 is black on white."
    )
    val minContrast: Double = DEFAULT_MIN_CONTRAST,
    @Default("{}")
    @Help(
        "Overrides per button type. The key is the base id of the slot's button type (the text before the first ':', " +
            "e.g. 'view' for 'view:home'); the value gives the text and shadow colours for that type."
    )
    val byButtonType: Map<String, ButtonTextOverride> = emptyMap(),
) {
    /** Text colour (0xRRGGBB) for a button of [buttonType]; an unreadable value falls back one level up. */
    fun textRgb(buttonType: String? = null): Int =
        override(buttonType)?.textColor.asRgb() ?: textColor.asRgb() ?: ParsedDefaults.TEXT

    /** Shadow colour (0xRRGGBB) for a button of [buttonType], or null for no explicit shadow. */
    fun shadowRgb(buttonType: String? = null): Int? {
        val specific = override(buttonType)?.shadowColor.asRgb()
        if (specific != null) return specific
        return if (shadowColor.isBlank()) null else shadowColor.asRgb() ?: ParsedDefaults.SHADOW
    }

    /** [minContrast] held inside the range the editor field allows. */
    fun minContrastRatio(): Double = minContrast.coerceIn(1.0, 21.0)

    /**
     * [name] coloured with this style when nothing in it carries a colour; a name that sets one anywhere in its
     * tree (MiniMessage puts `<red>` and `<gradient>` on the children) is left untouched, shadow included
     * (a shadow chosen for the default colour would clash with another).
     *
     * [rarityColoured] marks an item whose vanilla rarity (not common) already colours its name: it keeps that
     * colour unless an explicit [byButtonType] override exists for [buttonType].
     */
    fun styleName(name: Component, buttonType: String?, rarityColoured: Boolean = false): Component {
        if (hasOwnStyle(name)) return name
        if (rarityColoured && override(buttonType) == null) return name
        val coloured = name.color(TextColor.color(textRgb(buttonType)))
        val shadow = shadowRgb(buttonType) ?: return coloured
        return coloured.shadowColorIfAbsent(ShadowColor.shadowColor(OPAQUE or shadow))
    }

    /** True when [component] or any descendant sets its own colour or shadow (a gradient is one colour per node). */
    private fun hasOwnStyle(component: Component): Boolean =
        component.color() != null || component.shadowColor() != null || component.children().any(::hasOwnStyle)

    private fun override(buttonType: String?): ButtonTextOverride? {
        if (buttonType.isNullOrEmpty()) return null
        return byButtonType[buttonType] ?: byButtonType[buttonType.substringBefore(':')]
    }

    private fun String?.asRgb(): Int? = this?.takeIf { it.isNotBlank() }?.let(::parseTextColor)
}

private const val OPAQUE = 0xFF000000.toInt()

/** Colours of one button type; an empty field inherits the value of [ButtonTextStyle]. */
data class ButtonTextOverride(
    @Help("Text colour (#RRGGBB, #RGB or a MiniMessage colour name) for this button type. Empty = the default text colour.")
    val textColor: String = "",
    @Help("Shadow colour (#RRGGBB) for this button type. Empty = the default shadow colour.")
    val shadowColor: String = "",
)

internal const val DEFAULT_TEXT_COLOR = "#FFFFFF"
internal const val DEFAULT_SHADOW_COLOR = "#3F3F3F"
internal const val DEFAULT_MIN_CONTRAST = 4.5

/** The defaults above as RGB, the last resort when a configured value cannot be read. */
private object ParsedDefaults {
    val TEXT: Int = DEFAULT_TEXT_COLOR.removePrefix("#").toInt(16)
    val SHADOW: Int = DEFAULT_SHADOW_COLOR.removePrefix("#").toInt(16)
}

private val HEX_COLOR = Regex("#([0-9A-Fa-f]{3}|[0-9A-Fa-f]{6})")

/** The 0xRRGGBB colour of [value] (`#rgb`, `#rrggbb` or a MiniMessage colour name such as `gold`, `dark_grey`), or null when unreadable. */
internal fun parseTextColor(value: String): Int? {
    val trimmed = value.trim()
    HEX_COLOR.matchEntire(trimmed)?.let { match ->
        val digits = match.groupValues[1].let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
        return digits.toInt(16)
    }
    return NamedTextColor.NAMES.value(trimmed.lowercase().replace("grey", "gray"))?.value()
}

/**
 * The style set in `gui_config`, or the defaults when the entry is absent or unreadable (tests, early start-up).
 * Read where a menu or a validation is built, never kept: a reload of the entry is seen by the next one.
 */
internal fun configuredButtonText(): ButtonTextStyle =
    runCatching { Query.find<GuiConfigEntry>().firstOrNull()?.buttonText }.getOrNull() ?: ButtonTextStyle()
