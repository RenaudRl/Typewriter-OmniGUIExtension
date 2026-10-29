package btcrenaud.gui

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.format.ShadowColor
import net.kyori.adventure.text.format.TextColor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The default colour of a button text and its per button type overrides. */
class ButtonTextStyleTest {

    /** The parse of GuiText.item (which needs a running server for its resolvers): MiniMessage, no root italic. */
    private fun item(template: String): Component =
        MiniMessage.miniMessage().deserialize(template).decoration(TextDecoration.ITALIC, false)

    @Test
    fun `the configuration carries the style with white text, the vanilla shadow and the WCAG AA threshold`() {
        val style = GuiConfigEntry().buttonText
        assertEquals(0xFFFFFF, style.textRgb())
        assertEquals(0x3F3F3F, style.shadowRgb())
        assertEquals(4.5, style.minContrastRatio())
    }

    @Test
    fun `outside a server the configured style is the default one`() {
        assertEquals(ButtonTextStyle(), configuredButtonText())
    }

    @Test
    fun `an override wins over the default for its button type only`() {
        val style = ButtonTextStyle(byButtonType = mapOf("close" to ButtonTextOverride(textColor = "#101010", shadowColor = "#EEEEEE")))
        assertEquals(0x101010, style.textRgb("close"))
        assertEquals(0xEEEEEE, style.shadowRgb("close"))
        assertEquals(0xFFFFFF, style.textRgb("open"))
        assertEquals(0x3F3F3F, style.shadowRgb("open"))
    }

    @Test
    fun `the base id before the first colon selects the override`() {
        val style = ButtonTextStyle(byButtonType = mapOf("view" to ButtonTextOverride(textColor = "gold")))
        assertEquals(0xFFAA00, style.textRgb("view:home"))
    }

    @Test
    fun `an empty field of an override inherits the default`() {
        val style = ButtonTextStyle(byButtonType = mapOf("close" to ButtonTextOverride(textColor = "#101010")))
        assertEquals(0x3F3F3F, style.shadowRgb("close"))
        val shadowOnly = ButtonTextStyle(byButtonType = mapOf("close" to ButtonTextOverride(shadowColor = "#000000")))
        assertEquals(0xFFFFFF, shadowOnly.textRgb("close"))
    }

    @Test
    fun `an empty shadow means no explicit shadow`() {
        assertNull(ButtonTextStyle(shadowColor = "").shadowRgb())
    }

    @Test
    fun `an unreadable colour falls back instead of failing`() {
        val style = ButtonTextStyle(textColor = "not a colour", shadowColor = "nope")
        assertEquals(0xFFFFFF, style.textRgb())
        assertEquals(0x3F3F3F, style.shadowRgb())
    }

    @Test
    fun `the minimum contrast stays inside the range of its field`() {
        assertEquals(1.0, ButtonTextStyle(minContrast = 0.0).minContrastRatio())
        assertEquals(21.0, ButtonTextStyle(minContrast = 99.0).minContrastRatio())
    }

    @Test
    fun `a name without colour takes the button colour and shadow`() {
        val style = ButtonTextStyle(byButtonType = mapOf("close" to ButtonTextOverride(textColor = "#112233")))
        val styled = style.styleName(Component.text("Close"), "close")
        assertEquals(TextColor.color(0x112233), styled.color())
        assertEquals(ShadowColor.shadowColor(0xFF3F3F3F.toInt()), styled.shadowColor())
    }

    @Test
    fun `a name with its own colour is left untouched`() {
        val own = Component.text("Close", NamedTextColor.RED)
        assertEquals(own, ButtonTextStyle().styleName(own, "close"))
    }

    @Test
    fun `a MiniMessage colour on the whole name leaves it untouched`() {
        // MiniMessage may fold a leading tag into the root (this case passes with a root-only test too).
        val name = item("<red>Fermer")
        assertEquals(name, ButtonTextStyle().styleName(name, "close"))
    }

    @Test
    fun `a MiniMessage colour carried by a child leaves the name untouched`() {
        val name = item("Fermer <red>vite</red>")
        assertNull(name.color(), "the colour sits on the child, not on the root")
        assertEquals(name, ButtonTextStyle().styleName(name, "close"))
    }

    @Test
    fun `a MiniMessage gradient leaves the name untouched`() {
        val name = item("<gradient:red:blue>x")
        assertEquals(name, ButtonTextStyle().styleName(name, "close"))
    }

    @Test
    fun `a shadow carried by a child leaves the name untouched`() {
        val name = Component.text("Close").append(Component.text("!").shadowColor(ShadowColor.shadowColor(0xFF112233.toInt())))
        assertEquals(name, ButtonTextStyle().styleName(name, "close"))
    }

    @Test
    fun `a name with no colour anywhere in its tree is coloured`() {
        val name = item("Fermer <b>vite</b>")
        assertEquals(TextColor.color(0xFFFFFF), ButtonTextStyle().styleName(name, "close").color())
    }

    @Test
    fun `a name that the vanilla rarity colours keeps its colour`() {
        val name = Component.text("Close")
        assertEquals(name, ButtonTextStyle().styleName(name, "close", rarityColoured = true))
    }

    @Test
    fun `an explicit override for the button type wins over the vanilla rarity colour`() {
        val style = ButtonTextStyle(byButtonType = mapOf("close" to ButtonTextOverride(textColor = "#112233")))
        assertEquals(TextColor.color(0x112233), style.styleName(Component.text("Close"), "close", rarityColoured = true).color())
        assertEquals(Component.text("Open"), style.styleName(Component.text("Open"), "open", rarityColoured = true))
    }

    @Test
    fun `no shadow is added when the shadow is switched off`() {
        val styled = ButtonTextStyle(shadowColor = "").styleName(Component.text("Close"), "close")
        assertNull(styled.shadowColor())
    }
}
