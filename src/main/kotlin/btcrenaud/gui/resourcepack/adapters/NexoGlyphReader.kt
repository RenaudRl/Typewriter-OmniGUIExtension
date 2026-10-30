package btcrenaud.gui.resourcepack.adapters

import com.typewritermc.engine.paper.logger
import net.kyori.adventure.key.Key
import org.bukkit.Bukkit

/**
 * The only place that touches Nexo's classes for glyphs, by reflection (see [btcrenaud.gui.editor.pack.carrier.NexoCarrier]
 * for why Nexo is not a compile-time dependency); [NexoRPAdapter] only calls it once Nexo is enabled.
 *
 * API: Nexo 1.29.1 (javap on nexo-1.29.1.jar), `NexoPlugin.instance()` (static), `fontManager()`, `FontManager.glyphs()`
 * (a collection of `com.nexomc.nexo.glyphs.Glyph`); `Glyph.getId()`, `getTexture()` (a key, the `bitmap` file),
 * `getHeight()`, `getUnicodes()` (one string per row of the bitmap). Docs https://docs.nexomc.com/configuration/glyphs.
 * Nexo fills its fonts in `NexoPlugin.reload()`, on the thread of `onEnable`, before it generates a pack: they are
 * readable as soon as the plugin is enabled.
 */
internal object NexoGlyphReader {

    /**
     * @param loader the class loader of the Nexo plugin (the default is the one the server holds for it): the
     * extension's own loader does not see Nexo's classes. `null` means Nexo is not enabled.
     */
    fun read(loader: ClassLoader? = Bukkit.getPluginManager().getPlugin("Nexo")?.javaClass?.classLoader): List<BitmapGlyphScan.Declaration> {
        val nexo = Class.forName("com.nexomc.nexo.NexoPlugin", false, loader ?: error("Nexo is not enabled"))
        val plugin = nexo.getMethod("instance").invoke(null)
        val fonts = plugin.javaClass.getMethod("fontManager").invoke(plugin)
        val glyphs = fonts.javaClass.getMethod("glyphs").invoke(fonts) as Collection<*>
        // One glyph that cannot be read (an animated one, say) is left out, not the whole font.
        return glyphs.mapNotNull { glyph ->
            try {
                declaration(glyph!!)
            } catch (failure: ReflectiveOperationException) {
                logger.warning("[GUI] A Nexo glyph could not be read and is left out: ${failure.cause ?: failure}")
                null
            } catch (failure: ClassCastException) {
                logger.warning("[GUI] A Nexo glyph could not be read and is left out: $failure")
                null
            }
        }
    }

    private fun declaration(glyph: Any): BitmapGlyphScan.Declaration {
        val type = glyph.javaClass
        val id = type.getMethod("getId").invoke(glyph) as String
        val rows = type.getMethod("getUnicodes").invoke(glyph) as List<*>
        return BitmapGlyphScan.Declaration(
            id = "nexo:$id",
            name = id,
            file = (type.getMethod("getTexture").invoke(glyph) as Key).asString(),
            height = type.getMethod("getHeight").invoke(glyph) as Int,
            cells = rows.map { row -> (row as String).codePoints().toArray().toList() },
        )
    }
}
