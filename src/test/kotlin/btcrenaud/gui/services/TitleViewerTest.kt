package btcrenaud.gui.services

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.api.GuiText
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The viewer path of [TitleCompiler.compile]: a PlaceholderAPI value (stood in by a map) is text, never
 * MiniMessage, while the template's own tags stay interpreted. Without a server the engine parse is the
 * plain MiniMessage fed with the same resolvers.
 */
class TitleViewerTest {

    init {
        EngineLoggerStub.install()
    }

    private val trap = "<shift:-400><font:x>evil"

    private fun plain(component: Component): String =
        ((component as? TextComponent)?.content() ?: "") + component.children().joinToString("") { plain(it) }

    /** Number of components carrying a font: each `<shift>` and each `<font>` leaves one. */
    private fun fonted(component: Component): Int =
        (if (component.font() != null) 1 else 0) + component.children().sumOf(::fonted)

    private val render: (String, Array<TagResolver>) -> Component =
        { body, resolvers -> MiniMessage.miniMessage().deserialize(body, *resolvers) }

    /** What the title compiler hands to the parser when a viewer is given. */
    private fun forViewer(values: Map<String, String>): (String) -> Component =
        { GuiText.parse(it, { token -> values[token] ?: token }, render) }

    private fun compile(template: String, viewer: ((String) -> Component)? = null): Component =
        if (viewer == null) TitleCompiler.compileRaw(template) else TitleCompiler.compileRaw(template, null, viewer)

    @Test
    fun `a trapped placeholder value is shown as literal text`() {
        val title = compile("Guild: %guild%", forViewer(mapOf("%guild%" to trap)))

        assertEquals("Guild: $trap", plain(title))
        assertEquals(0, fonted(title))
    }

    @Test
    fun `the same value substituted into the template beforehand is the injection being closed`() {
        val title = compile("Guild: ${trap}")

        assertTrue(fonted(title) > 0)
    }

    @Test
    fun `the tags of the template itself stay interpreted around a trapped value`() {
        val title = compile("<shift:5>%guild%<shift:7>", forViewer(mapOf("%guild%" to trap)))

        assertEquals(2, fonted(title))
        assertTrue(plain(title).contains(trap))
    }

    @Test
    fun `a viewport shift prefix is applied to the template, not to the value`() {
        val title = TitleCompiler.compileRaw(
            "%guild%",
            btcrenaud.gui.api.Viewport(x = 1),
            forViewer(mapOf("%guild%" to trap)),
        )

        assertEquals(1, fonted(title))
        assertTrue(plain(title).endsWith(trap))
    }

    @Test
    fun `a template without placeholder renders as without viewer`() {
        val template = "<red>Shop <shift:4>Menu</red>"
        val values = mapOf("%guild%" to trap)
        val baseline = render(template, GuiText.resolvers().toTypedArray())

        assertEquals(baseline, compile(template, forViewer(values)))
        assertEquals(baseline, GuiText.parse(template, null, render))
        assertEquals(compile("<red>Shop</red>"), compile("<red>Shop</red>", forViewer(values)))
    }

    @Test
    fun `a token the provider leaves unchanged renders as without viewer`() {
        val template = "Hello %nobody%"

        assertEquals(compile(template), compile(template, forViewer(emptyMap())))
    }

    @Test
    fun `a resolved value differs from the raw token`() {
        assertNotEquals(compile("%guild%"), compile("%guild%", forViewer(mapOf("%guild%" to "Alpha"))))
    }
}
