package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.editor.assets.BitmapChar
import btcrenaud.gui.editor.assets.GuiFonts
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.flattener.ComponentFlattener
import net.kyori.adventure.text.format.TextDecoration

/**
 * Real advance, in GUI pixels, of a text once the client has laid it out: this is what lets
 * `<gui_line>` align a text inside a width and bring the cursor back to where it started.
 *
 * Client rules: a character's advance comes from the font that holds it; bold adds one pixel
 * to every character that is not a space.
 */
object GuiLineMeasure {

    /**
     * Advance of a character missing from its font: the client's "missing" glyph (5 px + 1).
     * Accepted approximation: the client draws it although the alphabet does not define it.
     */
    private const val MISSING_GLYPH_ADVANCE = 6

    private const val BOLD_EXTRA = 1

    // Adventure's flattener, not PlainTextComponentSerializer: tests may replace its provider.
    private val flattener = ComponentFlattener.basic()

    /**
     * @param root the content of the `<gui_line>`, before it is given its font.
     * @param alphabet the base font of the text: the one the content inherits.
     * @param glyphAdvance advance of a private-use glyph known to the pack (image), null when unknown.
     */
    fun advance(root: Component, alphabet: TextAlphabet, glyphAdvance: (codepoint: Int) -> Int?): Int =
        measure(root, alphabet, glyphAdvance, font = alphabet.key, bold = false)

    private fun measure(
        component: Component,
        alphabet: TextAlphabet,
        glyphAdvance: (Int) -> Int?,
        font: Key,
        bold: Boolean,
    ): Int {
        val ownFont = component.font() ?: font
        val ownBold = when (component.decoration(TextDecoration.BOLD)) {
            TextDecoration.State.TRUE -> true
            TextDecoration.State.FALSE -> false
            TextDecoration.State.NOT_SET -> bold
        }
        val own = ownText(component).codePoints().toArray().sumOf {
            codepointAdvance(it, ownFont, ownBold, alphabet, glyphAdvance)
        }
        return own + component.children().sumOf { measure(it, alphabet, glyphAdvance, ownFont, ownBold) }
    }

    /**
     * Own text of [component], children excluded (measured apart, with their style): the key or
     * fallback of a translatable, the pattern of a selector, then keybind and score.
     */
    private fun ownText(component: Component): String {
        val text = StringBuilder()
        flattener.flatten(component.children(emptyList())) { text.append(it) }
        return text.toString()
    }

    private fun codepointAdvance(
        codepoint: Int,
        font: Key,
        bold: Boolean,
        alphabet: TextAlphabet,
        glyphAdvance: (Int) -> Int?,
    ): Int {
        if (font == GuiFonts.SPACE) return spaceAdvance(codepoint)
        val known = if (font == alphabet.key) alphabet.advances[codepoint] else glyphAdvance(codepoint) ?: alphabet.advances[codepoint]
        val base = known ?: MISSING_GLYPH_ADVANCE
        return if (bold && codepoint != ' '.code) base + BOLD_EXTRA else base
    }

    /** Advance of a character of the `gui:space` font ([btcrenaud.gui.editor.assets.MagicDigitFontGenerator]). */
    private fun spaceAdvance(codepoint: Int): Int = when (codepoint) {
        in BitmapChar.POSITIVE_SPACE_START until BitmapChar.POSITIVE_SPACE_START + BitmapChar.POSITIVE_SPACE_COUNT ->
            codepoint - BitmapChar.POSITIVE_SPACE_START + 1
        in BitmapChar.NEGATIVE_SPACE_START until BitmapChar.NEGATIVE_SPACE_START + BitmapChar.NEGATIVE_SPACE_COUNT ->
            -(codepoint - BitmapChar.NEGATIVE_SPACE_START + 1)
        else -> 0
    }
}
