package btcrenaud.gui

import btcrenaud.gui.api.GuiText
import btcrenaud.gui.services.TitleCompiler
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The title an `open_gui` entry hands to its menu ([entryTitle]): the raw template for the session, and a
 * fallback Component, both free of a pre-substituted PlaceholderAPI value. A trapped value (stood in by a map)
 * must come out as literal text.
 */
class EntryTitleTest {

    init {
        EngineLoggerStub.install()
    }

    private val trap = "<shift:-400><font:x>evil"
    private val values = mapOf("%guild%" to trap)

    private val render: (String, Array<TagResolver>) -> Component =
        { body, resolvers -> MiniMessage.miniMessage().deserialize(body, *resolvers) }

    /** What `open_gui` passes as `parse`: the player-aware parse, with PlaceholderAPI replaced by [values]. */
    private val parse: (String) -> Component = { GuiText.parse(it, { token -> values[token] ?: token }, render) }

    private fun plain(component: Component): String =
        ((component as? TextComponent)?.content() ?: "") + component.children().joinToString("") { plain(it) }

    private fun fonted(component: Component): Int =
        (if (component.font() != null) 1 else 0) + component.children().sumOf(::fonted)

    @Test
    fun `the raw title keeps the placeholder token, never its value`() {
        val title = entryTitle("Guild: %guild%", parse)

        assertEquals("Guild: %guild%", title.raw)
    }

    @Test
    fun `the fallback title shows a trapped value as literal text`() {
        val component = entryTitle("Guild: %guild%", parse).component!!

        assertEquals("Guild: $trap", plain(component))
        assertEquals(0, fonted(component))
    }

    @Test
    fun `the session renders the raw title with a trapped value as literal text`() {
        val raw = entryTitle("<shift:5>%guild%", parse).raw!!

        val rendered = TitleCompiler.compileRaw(raw, null, parse)

        assertEquals(1, fonted(rendered))
        assertTrue(plain(rendered).endsWith(trap))
    }

    @Test
    fun `an empty template gives no title`() {
        val title = entryTitle("", parse)

        assertNull(title.raw)
        assertNull(title.component)
    }
}
