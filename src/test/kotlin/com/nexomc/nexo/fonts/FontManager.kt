package com.nexomc.nexo.fonts

import com.nexomc.nexo.NexoPlugin
import com.nexomc.nexo.glyphs.Glyph

/** Transcription of `public final java.util.Collection<com.nexomc.nexo.glyphs.Glyph> glyphs();` (javap, nexo-1.29.1.jar). */
class FontManager {
    fun glyphs(): Collection<Glyph> = NexoPlugin.glyphs
}
