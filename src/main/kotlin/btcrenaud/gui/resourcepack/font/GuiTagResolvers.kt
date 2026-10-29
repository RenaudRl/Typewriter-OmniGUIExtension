package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.MagicDigitFontGenerator
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.Modifying
import net.kyori.adventure.text.minimessage.tag.Tag
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver

/**
 * Internal MiniMessage resolvers for `<shift:N>` and `<gui_line>`, so compiled GUI titles render
 * pixel-perfectly WITHOUT CraftEngine.
 *
 * `<shift:N>` inserts the Magic Digit space character(s) advancing the text cursor by N pixels
 * (negative = backwards), in the `gui:space` font of the standalone pack
 * ([MagicDigitFontGenerator]) — the tag is therefore self-contained and never needed CraftEngine.
 *
 * Used by the title/item MiniMessage parsing in OpenGuiActionEntry. When CraftEngine IS present
 * its own `shift` and `image` tags take precedence, keeping existing packs unchanged; `gui_line`
 * has no CraftEngine counterpart and is always resolved here.
 */
object GuiTagResolvers {

    /** `<shift:N>` — advances the cursor by N pixels using Magic Digit spaces. */
    fun shift(): TagResolver = TagResolver.resolver("shift") { args, _ ->
        val amount = args.popOr("shift needs an amount").asInt().orElse(0)
        Tag.selfClosingInserting(MagicDigitFontGenerator.spaceComponent(amount))
    }

    /**
     * `<gui_line:T:ALIGN:W:ALPHABET>content</gui_line>` — writes [content] at the height
     * [GuiLineSpec.ascent] in the given alphabet, aligned in the width W, then brings the cursor
     * back to its starting point: a text of variable length does not shift the rest of the title.
     *
     * The content is already resolved (placeholders included) when the tag receives it. Alphabet
     * not (yet) available: the content stays as is, on the title line.
     *
     * @param alphabetOf the alphabet in memory; must never read the disk (game thread).
     * @param registry knows the advance of the images placed in the content; null = unknown.
     */
    fun line(alphabetOf: (Key) -> TextAlphabet?, registry: ResourcePackRegistry?): TagResolver =
        TagResolver.resolver(GuiLineSpec.TAG) { args, context ->
            val arguments = buildList { while (args.hasNext()) add(args.pop().value()) }
            val spec = GuiLineSpec.parse(arguments)
                ?: throw context.newException("$TAG_USAGE: unreadable arguments", args)
            val alphabet = alphabetOf(spec.alphabet)
            if (alphabet == null) Tag.inserting(Component.empty()) else lineTag(spec, alphabet, registry)
        }

    /** [line] with the alphabets in the [TextAlphabets] cache: what a title compiled at runtime uses. */
    fun line(registry: ResourcePackRegistry?): TagResolver = line(TextAlphabets::cachedOrWarmUp, registry)

    private const val TAG_USAGE = "<gui_line:T:left|center|right:W:namespace:path>"

    private fun lineTag(spec: GuiLineSpec, alphabet: TextAlphabet, registry: ResourcePackRegistry?): Tag =
        object : Modifying {
            // MiniMessage re-appends the children of `current` after the root's result: the root
            // already carries them in its wrapper, so deeper nodes return `empty()` (ignored by append).
            override fun apply(current: Component, depth: Int): Component {
                if (depth != 0) return Component.empty()
                val glyphs by lazy { registry?.let { glyphAdvances(it) }.orEmpty() }
                val width = GuiLineMeasure.advance(current, alphabet) { glyphs[it] }
                val lead = spec.lead(width)
                return Component.text()
                    .append(space(lead))
                    .append(current.font(GuiFonts.line(alphabet.key, spec.ascent)))
                    .append(space(-(lead + width)))
                    .build()
            }
        }

    /** A spacing that ignores the surrounding bold, which would add one pixel to every character. */
    private fun space(pixels: Int): Component =
        if (pixels == 0) Component.empty() else MagicDigitFontGenerator.spaceComponent(pixels).decoration(TextDecoration.BOLD, false)

    /** Advance of the registry glyphs by codepoint: [GlyphInfo.advance], else drawn width + 1 pixel of spacing. */
    internal fun glyphAdvances(registry: ResourcePackRegistry): Map<Int, Int> =
        registry.getAllGlyphs()
            .filter { it.unicode != Char.MIN_VALUE } // a glyph with no codepoint must not shadow U+0000
            .associate { it.unicode.code to (it.advance ?: (it.width + 1)) }
}
