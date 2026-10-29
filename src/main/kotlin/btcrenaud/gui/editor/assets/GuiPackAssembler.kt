package btcrenaud.gui.editor.assets

import btcrenaud.gui.GuiConstants
import btcrenaud.gui.editor.pack.PackFingerprint
import btcrenaud.gui.resourcepack.PackPathGuard
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.font.GuiLineSpec
import btcrenaud.gui.resourcepack.font.TextAlphabet
import btcrenaud.gui.resourcepack.font.TextAlphabets
import btcrenaud.gui.viewport.FrameSet
import btcrenaud.gui.viewport.ViewportPack
import btcrenaud.gui.viewport.ViewportSource
import btcrenaud.gui.viewport.ViewportSpec
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.engine.paper.logger
import net.kyori.adventure.key.Key
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.SortedMap
import java.util.TreeMap

/**
 * What the GUI contributes to a resource pack, as files: the same content whoever carries it.
 *
 * [files] maps a path inside the pack to its bytes, sorted so the same input always gives the same
 * pack. [frames] are the viewport frames the title render needs: publish them to
 * [btcrenaud.gui.viewport.ViewportFrames] only once the pack that carries [files] is written.
 */
class GuiPackContent(val files: SortedMap<String, ByteArray>, val frames: Map<String, FrameSet>)

/**
 * Builds the [GuiPackContent] of the published pages: the title fonts ([GuiFontSet]), the nine-patch
 * bitmaps ([NinePatchAssetGenerator]) and the baked viewports ([ViewportPack]), next to the textures
 * dropped on disk.
 *
 * This is the seam between "what the GUI needs" and "who ships it". The Standalone provider writes
 * these files into its own zip ([StandalonePackGenerator]); the CraftEngine, Nexo and ItemsAdder
 * providers (L3) inject the same files into the pack of their plugin.
 *
 * Reads and writes the disk and decodes images: never call it from a game thread.
 *
 * Pack layout:
 * ```
 * pack.mcmeta
 * pack.png                                      <- optional, from assetsDir
 * assets/gui/font/space.json                    <- `<shift:N>`
 * assets/gui/font/glyphs.json                   <- hand-made providers from the .json files of assetsDir/font
 * assets/gui/font/ascent_<n>.json               <- compiled title glyphs, by height
 * assets/gui/font/line/<ns>/<path>/a<T>.json    <- `<gui_line>` alphabets at ascent T
 * assets/gui/font/viewport/<key>.json           <- one font per scrolling viewport
 * assets/gui/textures/font/...                  <- textures of the hand-made providers
 * assets/gui/textures/viewport/<key>.png        <- viewport sheets
 * assets/gui/omnigui.fingerprint                <- SHA-256 of all the above ([PackFingerprint]), the receipt of a plugin's rebuild
 * assets/minecraft/textures/gui/...             <- assetsDir/generated
 * assets/minecraft/textures/gui/custom/...      <- assetsDir/custom
 * assets/minecraft/textures/gui/ninepatch/...   <- derived nine-patch bitmaps
 * ```
 * Nothing is written to `minecraft:default` (see [GuiFonts]), and no Mojang asset is embedded: a font
 * derived from the Vanilla alphabet points at `minecraft:font/...`, which every client already has.
 */
object GuiPackAssembler {

    /** Description of the pack when the configuration sets none. */
    const val DEFAULT_DESCRIPTION = "OmniGUI resource pack"

    private val gson = GsonBuilder().setPrettyPrinting().create()

    /** Extensions copied from the asset folders; `.json` is excluded, the font files are generated. */
    private val TEXTURE_EXTENSIONS = setOf(".png", ".mcmeta")

    /** Folders of [assetsDir] written into the pack, with the pack path they land under. */
    private val TEXTURE_ROOTS = listOf(
        "font" to "assets/gui/textures/font/",
        "generated" to "assets/minecraft/textures/gui/",
        "custom" to "assets/minecraft/textures/gui/custom/",
        "ninepatch" to "assets/minecraft/textures/gui/ninepatch/",
    )

    /**
     * @param assetsDir the textures and hand-made providers on disk; `ninepatch/` is (re)written there.
     * @param pagesDir the published pages, where the compiled titles and viewports are read.
     * @param registry where the sources of nine-patch layers and viewport elements are resolved.
     * @param alphabetOf the alphabet of a `<gui_line>`; one that cannot be read drops its lines.
     * @param warn receives every problem that drops something from the pack.
     */
    fun assemble(
        assetsDir: Path,
        pagesDir: Path,
        registry: ResourcePackRegistry,
        description: String = DEFAULT_DESCRIPTION,
        alphabetOf: (Key) -> TextAlphabet? = { TextAlphabets.load(it) },
        warn: (String) -> Unit = { logger.warning(it) },
    ): GuiPackContent {
        val published = scanPages(pagesDir, warn)

        // Nine-patches first: a viewport element may be one of them (`ninepatch/<key>.png`).
        NinePatchAssetGenerator.generate(assetsDir, registry, pagesDir, warn)

        val viewports = ViewportPack.build(published.viewports, { viewportSource(assetsDir, registry, it, warn) }, warn)
        // A glyph sheet of a pack plugin keeps its split in the height fonts: read as one cell, it would be squashed.
        val fontSet = GuiFontSet.withSheetGrids(
            GuiFontSet.build(
                customProviders = customProviders(assetsDir.resolve("font"), warn),
                compiled = published.compiled,
                lines = lineFonts(published.lines, alphabetOf),
            ),
            registry.getSheetGrids(),
        )
        // Several characters can share a texture: one line per file.
        fontSet.rejected.distinct().forEach { warn("[GUI] Dropping font provider (${it.reason}): ${it.file}") }

        val files = TreeMap<String, ByteArray>()
        files["pack.mcmeta"] = packMcmeta(description)
        readIfRegular(assetsDir, assetsDir.resolve("pack.png"), warn)?.let { files["pack.png"] = it }
        for ((font, providers) in fontSet.fonts + viewports.fonts) {
            files[GuiFonts.zipPath(font)] = fontJson(providers)
        }
        for ((folder, prefix) in TEXTURE_ROOTS) copyTextures(assetsDir.resolve(folder), prefix, files, warn)
        files.putAll(viewports.textures)
        files[PackFingerprint.PATH] = PackFingerprint.of(files).toByteArray(StandardCharsets.UTF_8)
        return GuiPackContent(files, viewports.frames)
    }

    private data class Published(
        val compiled: List<GuiFontSet.CompiledProvider>,
        val lines: List<GuiLineSpec>,
        val viewports: List<ViewportSpec>,
    )

    /** What the published titles ask of the pack. Pages in name order: budgets and key conflicts settle the same way every time. */
    private fun scanPages(pagesDir: Path, warn: (String) -> Unit): Published {
        val compiled = mutableListOf<GuiFontSet.CompiledProvider>()
        val lines = mutableListOf<GuiLineSpec>()
        val viewports = mutableListOf<ViewportSpec>()
        if (!Files.isDirectory(pagesDir)) return Published(compiled, lines, viewports)

        val pages = Files.list(pagesDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }.sorted().toList()
        }
        for (page in pages) {
            val entries = try {
                Files.newBufferedReader(page, StandardCharsets.UTF_8).use { JsonParser.parseReader(it) }
                    .takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray
            } catch (failure: Exception) {
                warn("[GUI] Page ${page.fileName} unreadable, its titles are left out of the pack: ${failure.message}")
                null
            } ?: continue
            for (entry in entries.filterIsInstance<JsonObject>()) {
                compiled += GuiFontSet.compiledOf(entry)
                lines += GuiFontSet.linesOf(entry)
                viewports += ViewportPack.specsOf(entry, warn)
            }
        }
        return Published(compiled, lines, viewports)
    }

    /** Bytes of a viewport element: a registry asset, or a nine-patch bitmap just derived on disk. */
    private fun viewportSource(assetsDir: Path, registry: ResourcePackRegistry, source: ViewportSource, warn: (String) -> Unit): ByteArray? = when (source) {
        is ViewportSource.Asset -> registry.getGlyphTexture(source.id)
        // `ViewportSpec` only admits 8 hexadecimal digits: never a path.
        is ViewportSource.NinePatch -> assetsDir.resolve("ninepatch").let { readIfRegular(it, it.resolve("${source.key}.png"), warn) }
    }

    private fun lineFonts(lines: List<GuiLineSpec>, alphabetOf: (Key) -> TextAlphabet?): List<GuiFontSet.LineFont> {
        val alphabets = lines.map { it.alphabet }.distinct().associateWith(alphabetOf)
        return lines.mapNotNull { line ->
            alphabets[line.alphabet]?.let { GuiFontSet.LineFont(line.alphabet, line.ascent, it.providers) }
        }
    }

    /** Providers dropped by hand in `font/<name>.json`; they go to [GuiFonts.GLYPHS]. */
    private fun customProviders(fontDir: Path, warn: (String) -> Unit): List<JsonObject> {
        if (!Files.isDirectory(fontDir)) return emptyList()
        val definitions = Files.list(fontDir).use { stream ->
            stream.filter { it.fileName.toString().endsWith(".json") }.sorted().toList()
        }
        return definitions.flatMap { file ->
            try {
                val json = Files.newBufferedReader(file, StandardCharsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
                if (json.has("providers")) json.getAsJsonArray("providers").filterIsInstance<JsonObject>() else listOf(json)
            } catch (failure: Exception) {
                warn("[GUI] Custom font provider ${file.fileName} unreadable, left out: ${failure.message}")
                emptyList()
            }
        }
    }

    private fun copyTextures(dir: Path, prefix: String, into: MutableMap<String, ByteArray>, warn: (String) -> Unit) {
        if (!Files.isDirectory(dir)) return
        val found = Files.walk(dir).use { stream ->
            stream.filter { Files.isRegularFile(it) && TEXTURE_EXTENSIONS.any { extension -> it.fileName.toString().lowercase().endsWith(extension) } }.toList()
        }
        for (file in found) {
            // A link dropped in an asset folder must not carry a file from elsewhere into the pack.
            if (!PackPathGuard.staysUnder(dir, file)) {
                warn("[GUI] ${dir.relativize(file)} leaves $dir through a link: not added to the pack.")
                continue
            }
            into.putIfAbsent(prefix + dir.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file))
        }
    }

    /** [file] when it is a regular file that stays under [root] once links are resolved; a link must not carry a file from elsewhere into the pack. */
    private fun readIfRegular(root: Path, file: Path, warn: (String) -> Unit): ByteArray? {
        if (!Files.isRegularFile(file)) return null
        if (!PackPathGuard.staysUnder(root, file)) {
            warn("[GUI] ${file.fileName} leaves $root through a link: not added to the pack.")
            return null
        }
        return Files.readAllBytes(file)
    }

    /**
     * Format range per https://minecraft.wiki/w/Pack.mcmeta: a pack that supports resource formats
     * below 65 (clients before 1.21.9) must carry `pack_format` and `supported_formats`; clients from
     * 1.21.9 on read `min_format` / `max_format` instead and ignore those two.
     */
    internal fun packMcmeta(description: String): ByteArray = JsonObject().apply {
        add("pack", JsonObject().apply {
            addProperty("pack_format", GuiConstants.PACK_FORMAT)
            add("supported_formats", JsonObject().apply {
                addProperty("min_inclusive", GuiConstants.PACK_FORMAT)
                addProperty("max_inclusive", GuiConstants.PACK_MAX_FORMAT)
            })
            addProperty("min_format", GuiConstants.PACK_FORMAT)
            addProperty("max_format", GuiConstants.PACK_MAX_FORMAT)
            addProperty("description", description)
        })
    }.let { gson.toJson(it).toByteArray(StandardCharsets.UTF_8) }

    private fun fontJson(providers: JsonArray): ByteArray =
        gson.toJson(JsonObject().apply { add("providers", providers) }).toByteArray(StandardCharsets.UTF_8)
}
