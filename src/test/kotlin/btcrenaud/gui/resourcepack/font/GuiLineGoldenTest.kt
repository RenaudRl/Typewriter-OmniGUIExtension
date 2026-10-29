package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.MagicDigitFontGenerator
import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.ResourcePackProvider
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Frozen reference of a `<gui_line>` as the runtime parser ([GuiTitleTags.resolvers], the path of every
 * title) composes it, on the Vanilla alphabet: the lead and the return of the cursor depend on the
 * advance of a pack image placed in the line, which only the registry of [GuiTitleTags] can give.
 * Retake the reference when the line format changes, do not touch it up.
 */
class GuiLineGoldenTest {

    private val imageCodepoint = 0xE900
    private val imageFont = Key.key("pack", "images")

    /** A pack image 10 px wide: it advances by 11 px (drawn width + 1 pixel of spacing). */
    private val provider = object : ResourcePackProvider {
        override val providerId = "golden"
        override val displayName = "golden"
        override val priority = 1
        override fun isAvailable() = true
        override fun getGlyphs(): Collection<GlyphInfo> = listOf(
            GlyphInfo("golden:image", "image", "gui/image.png", imageCodepoint.toChar(), width = 10, height = 10),
            GlyphInfo("golden:blank", "blank", "gui/blank.png", Char.MIN_VALUE, width = 99, height = 10),
        )
        override fun getGlyphTexture(glyphId: String): ByteArray? = null
        override fun getGlyphWidths(): Map<Int, Int> = emptyMap()
        override fun getAssets(): Collection<AssetInfo> = emptyList()
    }

    @AfterTest
    fun cleanUp() {
        GuiTitleTags.registry.unregister(provider.providerId)
    }

    /** `<img>`: the pack image, in its own font, as CraftEngine's `<image>` would insert it. */
    private val image = TagResolver.resolver("img") { _, _ ->
        Tag.selfClosingInserting(Component.text(String(Character.toChars(imageCodepoint))).font(imageFont))
    }

    private fun segments(component: Component, inherited: Key? = null): List<Pair<String, Key?>> {
        val font = component.font() ?: inherited
        val text = (component as? TextComponent)?.content().orEmpty()
        return (if (text.isEmpty()) emptyList() else listOf(text to font)) +
            component.children().flatMap { segments(it, font) }
    }

    private fun render(template: String): List<Pair<String, Key?>> =
        segments(MiniMessage.miniMessage().deserialize(template, *(GuiTitleTags.resolvers() + image).toTypedArray()))

    private val lineFont = GuiFonts.line(VanillaAlphabet.KEY, 5)

    private fun space(pixels: Int) = MagicDigitFontGenerator.spaceChar(pixels) to GuiFonts.SPACE

    private val template = "<gui_line:5:right:100:minecraft:default>Ai<img></gui_line>"

    @Test
    fun `a pack image in a right-aligned line advances by its registered width`() {
        GuiTitleTags.registry.register(provider)
        // Ai = 6 + 2, image = 10 + 1: the content is 19 px, the lead 81, the return -(81 + 19).
        assertEquals(
            listOf(space(81), "Ai" to lineFont, String(Character.toChars(imageCodepoint)) to imageFont, space(-100)),
            render(template),
        )
    }

    @Test
    fun `without a provider the image is measured as a missing character`() {
        assertEquals(false, render(template).first() == space(81), "the registered width is not guessed")
    }

    @Test
    fun `a glyph without a codepoint advances nothing and shadows nothing`() {
        GuiTitleTags.registry.register(provider)
        assertEquals(mapOf(imageCodepoint to 11), GuiTagResolvers.glyphAdvances(GuiTitleTags.registry))
    }
}
