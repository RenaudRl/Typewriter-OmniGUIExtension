package com.nexomc.nexo

import com.nexomc.nexo.fonts.FontManager
import com.nexomc.nexo.glyphs.Glyph

/**
 * Transcription of what `javap -public` shows in nexo-1.29.1.jar and the glyph reader calls: the static
 * `public static final com.nexomc.nexo.NexoPlugin instance();` and `public final com.nexomc.nexo.fonts.FontManager fontManager();`.
 * The real class extends `JavaPlugin`; this one does not need to. [glyphs] is what the font manager answers.
 */
class NexoPlugin {
    private val fonts = FontManager()

    fun fontManager(): FontManager = fonts

    companion object {
        @JvmStatic
        fun instance(): NexoPlugin = INSTANCE

        private val INSTANCE = NexoPlugin()

        /** What `FontManager.glyphs()` answers in the test. */
        var glyphs: List<Glyph> = emptyList()
    }
}
