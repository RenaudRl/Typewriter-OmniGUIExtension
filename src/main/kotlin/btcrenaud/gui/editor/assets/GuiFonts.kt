package btcrenaud.gui.editor.assets

import net.kyori.adventure.key.Key

/**
 * Fonts of the GUI resource pack. None of them lives in `minecraft:default`.
 *
 * Within one font the first provider defining a character wins: injecting our characters into
 * `minecraft:default` hid those of other plugins (CraftEngine emojis, proven in game on
 * 2026-09-27), and a single broken provider there made the client reject the whole pack. Each
 * family therefore has its own font, and a title combines them component by component — the
 * horizontal cursor is shared across fonts.
 */
object GuiFonts {

    const val NAMESPACE = "gui"

    /** `<shift:N>` spacing: a single `space` provider. */
    val SPACE: Key = Key.key(NAMESPACE, "space")

    /** Hand-made font providers dropped in `assets/font/`. */
    val GLYPHS: Key = Key.key(NAMESPACE, "glyphs")

    /**
     * Font of a title glyph drawn at a given height.
     *
     * The same character can exist at several heights without a new codepoint: two distinct fonts
     * never hide each other. A negative [ascent] is written `neg`, for readability.
     */
    fun ascent(ascent: Int): Key =
        Key.key(NAMESPACE, if (ascent < 0) "ascent_neg${-ascent}" else "ascent_$ascent")

    /**
     * Font derived from a text alphabet, for text whose top sits at [ascent]
     * (`gui:line/<ns>/<path>/a<T>`). A negative [ascent] reads `a-12`: the key is produced by
     * the `<gui_line>` tag and the pack, never typed by hand.
     */
    fun line(alphabet: Key, ascent: Int): Key =
        Key.key(NAMESPACE, "line/${alphabet.namespace()}/${alphabet.value()}/a$ascent")

    /** Dedicated font of a scrolling viewport: its frames are U+E000 + index there. */
    fun viewport(key: String): Key = Key.key(NAMESPACE, "viewport/$key")

    /** Location of a font definition inside the pack: `assets/<ns>/font/<path>.json`. */
    fun zipPath(font: Key): String = "assets/${font.namespace()}/font/${font.value()}.json"
}
