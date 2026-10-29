package btcrenaud.gui.resourcepack.adapters

import net.kyori.adventure.key.Key

/**
 * The only place that touches Nexo's classes for glyphs, by reflection (see [btcrenaud.gui.editor.pack.carrier.NexoCarrier]
 * for why Nexo is not a compile-time dependency); [NexoRPAdapter] only calls it once Nexo is enabled.
 *
 * API: Nexo 1.28.0, `NexoPlugin.instance().fontManager().glyphs()`; `Glyph.getId()`, `getTexture()` (a key, the
 * `bitmap` file), `getHeight()`, `getUnicodes()` (one string per row of the bitmap). Docs https://docs.nexomc.com/community-guides/api.md.
 */
internal object NexoGlyphReader {

    fun read(): List<BitmapGlyphScan.Declaration> {
        val nexo = Class.forName("com.nexomc.nexo.NexoPlugin")
        val plugin = nexo.getMethod("instance").invoke(null)
        val fonts = plugin.javaClass.getMethod("fontManager").invoke(plugin)
        val glyphs = fonts.javaClass.getMethod("glyphs").invoke(fonts) as Collection<*>
        return glyphs.map { glyph ->
            val type = glyph!!.javaClass
            val id = type.getMethod("getId").invoke(glyph) as String
            val rows = type.getMethod("getUnicodes").invoke(glyph) as List<*>
            BitmapGlyphScan.Declaration(
                id = "nexo:$id",
                name = id,
                file = (type.getMethod("getTexture").invoke(glyph) as Key).asString(),
                height = type.getMethod("getHeight").invoke(glyph) as Int,
                cells = rows.map { row -> (row as String).codePoints().toArray().toList() },
            )
        }
    }
}
