package btcrenaud.gui.api

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import kotlin.test.Test
import kotlin.test.assertEquals

/** The formats a PlaceholderAPI value may carry (LuckPerms prefix, nickname, rank tag), read as text with styles. */
class GuiTextLegacyValueTest {

    /** (text, colour, bold) per run of text, with the style a run inherits from its parents. */
    private fun runs(component: Component, inherited: Style = Style.empty()): List<Triple<String, TextColor?, Boolean>> {
        val style = inherited.merge(component.style())
        val own = (component as? TextComponent)?.content().orEmpty()
        val here = if (own.isEmpty()) emptyList()
        else listOf(Triple(own, style.color(), style.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE))
        return here + component.children().flatMap { runs(it, style) }
    }

    private fun value(raw: String) = runs(GuiText.legacyValue(raw))

    private val hex = TextColor.fromHexString("#18a514")

    @Test
    fun `section sign codes colour and format`() {
        assertEquals(listOf(Triple("Admin", NamedTextColor.RED as TextColor, true)), value("§c§lAdmin"))
    }

    @Test
    fun `ampersand codes colour and format`() {
        assertEquals(listOf(Triple("Admin", NamedTextColor.RED as TextColor, true)), value("&c&lAdmin"))
    }

    @Test
    fun `ampersand hex colour`() {
        assertEquals(listOf(Triple("VIP", hex, false)), value("&#18a514VIP"))
    }

    @Test
    fun `section sign hex colour`() {
        assertEquals(listOf(Triple("VIP", hex, false)), value("§#18a514VIP"))
    }

    @Test
    fun `repeated x hex colour with section signs`() {
        assertEquals(listOf(Triple("VIP", hex, false)), value("§x§1§8§a§5§1§4VIP"))
    }

    @Test
    fun `repeated x hex colour with ampersands`() {
        assertEquals(listOf(Triple("VIP", hex, false)), value("&x&1&8&a&5&1&4VIP"))
    }

    @Test
    fun `an ampersand that starts no code stays as it is`() {
        assertEquals(listOf(Triple("Fish & Chips &z &", null, false)), value("Fish & Chips &z &"))
        assertEquals(listOf(Triple("&#12345", null, false)), value("&#12345"))
    }

    @Test
    fun `a value stays literal text for MiniMessage`() {
        val parsed = GuiText.parse("%x%", { "&#18a514<shift:-300>A" }) { body, resolvers ->
            MiniMessage.miniMessage().deserialize(body, *resolvers)
        }
        assertEquals(listOf(Triple("<shift:-300>A", hex, false)), runs(parsed))
    }
}
