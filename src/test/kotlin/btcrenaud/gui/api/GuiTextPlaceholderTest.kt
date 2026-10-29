package btcrenaud.gui.api

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import kotlin.test.Test
import kotlin.test.assertEquals

/** How a PlaceholderAPI value enters the MiniMessage template, without a server. */
class GuiTextPlaceholderTest {

    private fun substitute(template: String, values: Map<String, String>, into: MutableList<TagResolver> = mutableListOf()) =
        GuiText.substitutePlaceholders(template, into) { values[it] ?: it }

    private fun plain(component: Component): String =
        ((component as? TextComponent)?.content() ?: "") + component.children().joinToString("") { plain(it) }

    private fun hasStyle(component: Component): Boolean =
        component.color() != null || component.children().any(::hasStyle)

    @Test
    fun `a literal less-than before the token does not let the value be read as MiniMessage`() {
        val body = substitute("a < b %guild%", mapOf("%guild%" to "<red>boom"))
        val parsed = MiniMessage.miniMessage().deserialize(body)

        assertEquals("a < b <red>boom", plain(parsed))
        assertEquals(false, hasStyle(parsed))
    }

    @Test
    fun `a value outside a tag is a component, never parsed again`() {
        val into = mutableListOf<TagResolver>()
        val body = substitute("hello %guild%", mapOf("%guild%" to "<red>boom"), into)

        assertEquals("hello <gui_papi_0>", body)
        assertEquals(1, into.size)
    }

    @Test
    fun `a tag argument keeps its plain value`() {
        assertEquals("<color:red>x", substitute("<color:%c%>x", mapOf("%c%" to "red")))
        assertEquals("<color:#ff0000>x", substitute("<color:%c%>x", mapOf("%c%" to "#ff0000")))
    }

    @Test
    fun `a token the provider leaves unchanged stays as it is`() {
        assertEquals("a < b %nobody%", substitute("a < b %nobody%", emptyMap()))
    }
}
