package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.editor.assets.FontGenerator
import btcrenaud.gui.editor.assets.TextureIds
import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.ResourcePackProvider
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.typewritermc.engine.paper.logger
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/**
 * Fallback provider that reads the textures of `generated/` under [assetsDir]: the Vanilla theme and
 * whatever the admin dropped there.
 *
 * What it answers is what the web editor copies into a compiled title, so it must match the pack:
 *  - `path` is the texture id the pack serves the file under (`minecraft:gui/<name>.png`, see
 *    `GuiPackAssembler`), not a disk path: the editor writes it in the `file` of a font provider;
 *  - the codepoint comes from the texture id ([stableCodepoints]), not from its rank in the folder:
 *    by rank, adding one texture moved the character of every texture after it, and a title
 *    compiled before drew another picture;
 *  - width, height and advance are read from the PNG ([BitmapGlyphWidth]), so the editor places the
 *    glyph and moves its cursor as the client does.
 *
 * Reads the disk: for the editor and the pack build only, never a game thread (it is not in the title
 * registry).
 */
class StandaloneRPProvider(
    private val assetsDir: Path
) : ResourcePackProvider {

    override val providerId = "standalone"
    override val displayName = "Standalone (Built-in)"
    override val priority = 10

    private val gson = Gson()
    private val fontGenerator = FontGenerator()
    private var cachedTextures: List<Texture>? = null
    private var cachedGlyphWidths: Map<Int, Int>? = null
    private var lastTextureScanTime = 0L
    private var lastGlyphWidthsScanTime = 0L

    companion object {
        /** Centralized pack_format constant — delegates to [GuiConstants.PACK_FORMAT]. */
        const val PACK_FORMAT = btcrenaud.gui.GuiConstants.PACK_FORMAT
    }

    private class Texture(val name: String, val codepoint: Int, val width: Int, val height: Int, val advance: Int) {
        val id get() = "standalone:$name"
        val textureId get() = "minecraft:gui/$name.png"
    }

    override fun isAvailable(): Boolean = true

    override fun getGlyphs(): Collection<GlyphInfo> = textures().map {
        GlyphInfo(it.id, it.name, it.textureId, it.codepoint.toChar(), it.width, it.height, it.advance)
    }

    override fun getGlyphTexture(glyphId: String): ByteArray? {
        val rawName = glyphId.substringAfter(":")
        val sanitized = rawName.let { name ->
            val withExt = if (name.endsWith(".png", ignoreCase = true)) name else "$name.png"
            withExt.map { if (it in " <>:\"/\\|?*") '_' else it }.joinToString("")
        }
        val file = assetsDir.resolve("generated").resolve(sanitized)
        return if (Files.isRegularFile(file)) Files.readAllBytes(file) else null
    }

    override fun getGlyphWidths(): Map<Int, Int> {
        val now = System.currentTimeMillis()
        if (cachedGlyphWidths != null && (now - lastGlyphWidthsScanTime) < 30_000) {
            return cachedGlyphWidths!!
        }
        lastGlyphWidthsScanTime = now

        val file = assetsDir.resolve("glyph_widths.json")
        if (Files.isRegularFile(file)) {
            cachedGlyphWidths = runCatching {
                val type = object : TypeToken<Map<String, Int>>() {}.type
                val raw: Map<String, Int> = gson.fromJson(Files.newBufferedReader(file), type)
                raw.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.toMap()
            }.getOrDefault(emptyMap())
        }
        if (cachedGlyphWidths.isNullOrEmpty()) {
            cachedGlyphWidths = fontGenerator.generateDefaultGlyphWidths()
        }
        return cachedGlyphWidths!!
    }

    override fun getAssets(): Collection<AssetInfo> = textures().map {
        AssetInfo(it.id, it.name, it.textureId, "\\u%04X".format(it.codepoint))
    }

    /** The PNGs of `generated/` that make a valid texture id and decode, read again after 30 s. */
    private fun textures(): List<Texture> {
        val now = System.currentTimeMillis()
        cachedTextures?.takeIf { now - lastTextureScanTime < 30_000 }?.let { return it }
        lastTextureScanTime = now

        val generated = assetsDir.resolve("generated")
        val files = if (!Files.isDirectory(generated)) emptyList() else Files.list(generated).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".png") }.toList()
        }
        // A name that is no texture id (capital, space) would make the client drop the whole font.
        val named = files.associateBy { it.fileName.toString().removeSuffix(".png") }
            .filterKeys { TextureIds.isValid("minecraft:gui/$it.png") }
        val codepoints = stableCodepoints(named.keys.map { "standalone:$it" })
        val textures = named.entries.sortedBy { it.key }.mapNotNull { (name, file) ->
            val codepoint = codepoints["standalone:$name"] ?: return@mapNotNull null
            val image = runCatching { ImageIO.read(file.toFile()) }.getOrNull() ?: return@mapNotNull null
            val metrics = BitmapGlyphWidth.metrics(image, 1, 1, image.height)
            Texture(name, codepoint, image.width, image.height, metrics.advance)
        }
        cachedTextures = textures
        logger.info("[GUI-Editor] Loaded ${textures.size} standalone assets from $assetsDir")
        return textures
    }
}

/** First codepoint of the standalone glyphs: after the MagicDigit positive spaces (E000-E0FF), before the negative ones (F000). */
internal const val STABLE_GLYPH_BASE = 0xE800

/** E800-EFFF. */
internal const val STABLE_GLYPH_CAPACITY = 2048

/**
 * Codepoint of each id, derived from the id (FNV-1a) so it does not move when another texture is added
 * or removed. A collision is resolved by linear probing in id order; beyond [STABLE_GLYPH_CAPACITY] ids
 * the next ones get none. Same scheme as the demo pack generator (`tools/demo/build-demo-menus.mjs`).
 */
internal fun stableCodepoints(ids: Collection<String>): Map<String, Int> {
    val taken = HashSet<Int>()
    val result = LinkedHashMap<String, Int>()
    for (id in ids.distinct().sorted()) {
        var slot = Math.floorMod(fnv1a(id), STABLE_GLYPH_CAPACITY)
        for (probe in 0 until STABLE_GLYPH_CAPACITY) {
            if (taken.add(slot)) {
                result[id] = STABLE_GLYPH_BASE + slot
                break
            }
            slot = (slot + 1) % STABLE_GLYPH_CAPACITY
        }
    }
    return result
}

private fun fnv1a(value: String): Int {
    var hash = 0x811C9DC5.toInt()
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        hash = (hash xor (byte.toInt() and 0xFF)) * 0x01000193
    }
    return hash
}
