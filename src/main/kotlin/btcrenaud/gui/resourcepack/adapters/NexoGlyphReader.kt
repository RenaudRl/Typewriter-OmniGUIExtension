package btcrenaud.gui.resourcepack.adapters

import com.nexomc.nexo.NexoPlugin

/**
 * The only place that touches Nexo's classes for glyphs: loaded on first use, which [NexoRPAdapter] only
 * triggers once Nexo is enabled.
 *
 * API: Nexo 1.28.0, `NexoPlugin.instance().fontManager().glyphs()`; `Glyph.getId()`, `getTexture()` (a key, the
 * `bitmap` file), `getHeight()`, `getUnicodes()` (one string per row of the bitmap). Docs https://docs.nexomc.com/community-guides/api.md.
 */
internal object NexoGlyphReader {

    fun read(): List<BitmapGlyphScan.Declaration> =
        NexoPlugin.instance().fontManager().glyphs().map { glyph ->
            BitmapGlyphScan.Declaration(
                id = "nexo:${glyph.id}",
                name = glyph.id,
                file = glyph.texture.asString(),
                height = glyph.height,
                cells = glyph.unicodes.map { row -> row.codePoints().toArray().toList() },
            )
        }
}
