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

    private fun fonted(component: Component): Int =
        (if (component.font() != null) 1 else 0) + component.children().sumOf(::fonted)

    /** The whole path: substitution, then the MiniMessage render with the OmniGUI tags (`<shift>`) registered. */
    private fun render(template: String, values: Map<String, String>): Component =
        GuiText.parse(template, { values[it] ?: it }) { body, resolvers -> MiniMessage.miniMessage().deserialize(body, *resolvers) }

    @Test
    fun `a literal less-than before the token does not let the value be read as MiniMessage`() {
        val body = substitute("a < b %guild%", mapOf("%guild%" to "<red>boom"))
        val parsed = MiniMessage.miniMessage().deserialize(body)

        assertEquals("a < b ", plain(parsed))
        assertEquals(false, hasStyle(parsed))
    }

    @Test
    fun `a shift tag in a value after a literal less-than shifts nothing`() {
        val parsed = render("a < b %guild%", mapOf("%guild%" to "<shift:-400>FAUX"))

        assertEquals(0, fonted(parsed))
        assertEquals(false, plain(parsed).contains("FAUX"))
    }

    @Test
    fun `a value that closes the tag argument and opens a shift tag shifts nothing`() {
        val parsed = render("<color:%c%>x", mapOf("%c%" to "red><shift:-400>"))

        // The emptied argument leaves an invalid colour tag, which MiniMessage prints as text: no shift, no font.
        assertEquals(0, fonted(parsed))
        assertEquals(false, plain(parsed).contains("-400"))
    }

    private fun clickEvents(component: Component): Int =
        (if (component.clickEvent() != null) 1 else 0) + component.children().sumOf(::clickEvents)

    @Test
    fun `a click tag in a value, in a book page or an item text, runs nothing`() {
        val trap = mapOf("%who%" to "<click:run_command:'/op x'>a")

        // The trap is real: the former path (substitute the value, then parse the result) yields the click.
        assertEquals(1, clickEvents(MiniMessage.miniMessage().deserialize("page " + trap.getValue("%who%"))))
        // The path of a book page and of an item name or lore: the template goes through GuiText, the value is text.
        assertEquals(0, clickEvents(render("page %who%", trap)))
        assertEquals(0, clickEvents(render("a < b %who%", trap)))
        assertEquals("page <click:run_command:'/op x'>a", plain(render("page %who%", trap)))
    }

    @Test
    fun `a colour word in a tag argument still colours`() {
        val parsed = render("<color:%c%>x", mapOf("%c%" to "red"))

        assertEquals("x", plain(parsed))
        assertEquals(true, hasStyle(parsed))
    }

    @Test
    fun `a placeholder with a space resolves, one with a tag bracket or a line break does not`() {
        assertEquals("hello <gui_papi_0>", substitute("hello %some placeholder%", mapOf("%some placeholder%" to "v")))
        assertEquals("hello %a<b%", substitute("hello %a<b%", mapOf("%a<b%" to "v")))
        assertEquals("hello %a\nb%", substitute("hello %a\nb%", mapOf("%a\nb%" to "v")))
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
