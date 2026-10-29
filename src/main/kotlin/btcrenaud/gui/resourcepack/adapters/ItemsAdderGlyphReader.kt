package btcrenaud.gui.resourcepack.adapters

import dev.lone.itemsadder.api.FontImages.FontImageWrapper

/**
 * The only place that touches ItemsAdder's classes for glyphs: loaded on first use, which [ItemsAdderRPAdapter]
 * only triggers once ItemsAdder is enabled.
 *
 * API: ItemsAdder API 4.0.17, `FontImageWrapper.getNamespacedIdsAndValueInRegistry()` (id and character of every font
 * image) and `FontImageWrapper.instance(id)` with `getWidth()` / `getHeight()`; read from the jar (Maven Central
 * `beer.devs:itemsadder-api`, sources https://github.com/LoneDev6/API-ItemsAdder; the wiki index is https://wiki.itemsadder.com/developers/java-api).
 */
internal object ItemsAdderGlyphReader {

    /** A font image: [unicode] is its character, [width] and [height] its size in GUI pixels. */
    class Image(val id: String, val unicode: Int, val width: Int, val height: Int)

    fun read(): List<Image> =
        FontImageWrapper.getNamespacedIdsAndValueInRegistry().mapNotNull { (id, value) ->
            val image = FontImageWrapper.instance(id)?.takeIf { it.exists() } ?: return@mapNotNull null
            if (value.codePointCount(0, value.length) != 1) return@mapNotNull null
            Image(id, value.codePointAt(0), image.width, image.height)
        }
}
