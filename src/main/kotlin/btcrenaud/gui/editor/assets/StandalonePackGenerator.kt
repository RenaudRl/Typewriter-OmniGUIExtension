package btcrenaud.gui.editor.assets

import btcrenaud.gui.editor.pack.PackFingerprint
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import btcrenaud.gui.resourcepack.adapters.StandaloneRPProvider
import btcrenaud.gui.viewport.ViewportFrames
import com.google.gson.GsonBuilder
import com.typewritermc.engine.paper.logger
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/**
 * The Standalone resource pack: the [GuiPackContent] of [GuiPackAssembler] written as a zip, for a
 * server that has no pack plugin. Hosting and delivery of that zip are [btcrenaud.gui.editor.GuiPackService]'s.
 *
 * The zip is reproducible: entries sorted, fixed timestamps. The same content gives the same bytes,
 * so the SHA-1 the clients compare does not change on a reload that changes nothing, and the file
 * on disk is only rewritten when its content does.
 */
object StandalonePackGenerator {

    private val gson = GsonBuilder().setPrettyPrinting().create()

    /** Entry time of every file of the zip: the DOS epoch, so that the bytes do not depend on the clock. */
    private val ENTRY_TIME: LocalDateTime = LocalDateTime.of(1980, 1, 1, 0, 0)

    /**
     * Generates the pack at [outputZip] and publishes its viewport frames. Returns whether it worked.
     *
     * Serialized: two generations would share the asset folders, the output file and the frames.
     * The frames are published only once the zip is written, so a failed run keeps the previous ones.
     * For a game-thread-free caller: this reads and writes the disk.
     *
     * @param assetsDir inputs on disk (`generated/`, `custom/`, `font/`, `pack.png`); `ninepatch/` is written there.
     * @param registry where nine-patch and viewport sources are resolved; by default the Standalone assets of [assetsDir].
     * @param pagesDir the published pages the titles are read from.
     */
    @JvmOverloads
    @Synchronized
    fun generatePack(
        assetsDir: Path,
        outputZip: Path,
        registry: ResourcePackRegistry = standaloneRegistry(assetsDir),
        pagesDir: Path = NinePatchAssetGenerator.DEFAULT_PAGES_DIR,
        description: String = GuiPackAssembler.DEFAULT_DESCRIPTION,
    ): Boolean = generate(assetsDir, outputZip, registry, pagesDir, description) != null

    /** The zip as it is now on disk, and whether this run changed the file (false: the previous generation was identical). */
    class Generated(val zip: ByteArray, val changed: Boolean, val fingerprint: String? = null)

    /**
     * [generatePack], returning the zip, or null on failure.
     *
     * [isCurrent] is asked once this generator's lock is held, then before the zip is written and again
     * before the frames are published: a caller that waited for the lock while a newer generation ran (a
     * reload came in) neither overwrites its zip nor replaces its frames. Null is returned then too.
     *
     * The lock is this object's, not the one of `GuiPackService.start`/`stop`: a reload that lands between
     * the last check and the write is not prevented. Its own generation waits for this lock and writes
     * after, so the newer pack is the one left on disk.
     *
     * @param handOver called with the content once the zip is written, before the frames are published: a pack
     * plugin that carries the pack takes the content there. A failure in it fails the generation.
     */
    @JvmOverloads
    @Synchronized
    fun generate(
        assetsDir: Path,
        outputZip: Path,
        registry: ResourcePackRegistry,
        pagesDir: Path,
        description: String,
        isCurrent: () -> Boolean = { true },
        handOver: (GuiPackContent) -> Unit = {},
    ): Generated? {
        try {
            if (!isCurrent()) return null
            ensureDefaultAssets(assetsDir)
            removeObsoleteSpaceTextures(assetsDir.resolve("font"))

            val content = GuiPackAssembler.assemble(assetsDir, pagesDir, registry, description)
            val zip = zipBytes(content)
            if (!isCurrent()) return null
            val changed = writeIfChanged(outputZip, zip)
            // A superseded build must not resync the files of a pack plugin that the newer load owns.
            if (!isCurrent()) return null
            handOver(content)
            // Not before: titles must never ask for frames that the written pack does not carry.
            if (!isCurrent()) return null
            ViewportFrames.replace(content.frames)

            logger.info("[GUI] Resource pack generated: $outputZip (${content.files.size} files, ${zip.size} bytes)")
            return Generated(zip, changed, PackFingerprint.of(content.files[PackFingerprint.PATH]))
        } catch (failure: Exception) {
            logger.warning("[GUI] Failed to generate the resource pack: $failure")
            return null
        }
    }

    /** The registry of a server with no pack plugin: the Standalone assets of [assetsDir] only. */
    fun standaloneRegistry(assetsDir: Path): ResourcePackRegistry =
        ResourcePackRegistry().apply { register(StandaloneRPProvider(assetsDir)) }

    private fun zipBytes(content: GuiPackContent): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((path, data) in content.files) {
                zip.putNextEntry(ZipEntry(path).apply { timeLocal = ENTRY_TIME })
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    /** Written beside then moved: a reader (the host, a plugin watching the file) never sees a half zip. */
    private fun writeIfChanged(target: Path, bytes: ByteArray): Boolean {
        // Size first: a different pack is usually a different length, and the file is then not read at all.
        if (Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong() && Files.readAllBytes(target).contentEquals(bytes)) return false
        target.toAbsolutePath().parent?.let(Files::createDirectories)
        val partial = target.resolveSibling("${target.fileName}.tmp")
        try {
            Files.write(partial, bytes)
            Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(partial)
        }
        return true
    }

    /**
     * Ensures the default asset directory contains the minimum required files
     * for a functional GUI resource pack. Creates placeholder PNG textures for
     * standard GUI elements (button backgrounds, panel borders, etc.) if missing.
     */
    fun ensureDefaultAssets(assetsDir: Path) {
        val generatedDir = assetsDir.resolve("generated")
        Files.createDirectories(generatedDir)
        Files.createDirectories(assetsDir.resolve("font"))
        Files.createDirectories(assetsDir.resolve("custom"))

        // Generate default GUI button textures if not present
        val defaultTextures = mapOf(
            "button_default" to createDefaultButtonPng(176, 18),
            "button_hover" to createHoverButtonPng(176, 18),
            "panel_background" to createPanelBackgroundPng(176, 96),
            "slot_highlight" to createSlotHighlightPng(18, 18),
            "scroll_up" to createScrollArrowPng(18, 18, up = true),
            "scroll_down" to createScrollArrowPng(18, 18, up = false),
            "tilemap_grid" to createTilemapGridPng(176, 90),
            "padding_1" to createSpacePng(1, 8),
            "padding_8" to createSpacePng(8, 8),
        )

        for ((name, pngBytes) in defaultTextures) {
            val file = generatedDir.resolve("$name.png")
            if (!Files.isRegularFile(file)) {
                Files.write(file, pngBytes)
                logger.info("[GUI] Generated default texture: $name.png")
            }
        }

        // Only the web editor reads this width map. The AWT font behind it can be missing on a headless
        // host, which must not cost the pack.
        val widthsFile = assetsDir.resolve("glyph_widths.json")
        if (!Files.isRegularFile(widthsFile)) {
            try {
                val widths = FontGenerator().generateDefaultGlyphWidths()
                Files.writeString(widthsFile, gson.toJson(widths.mapKeys { it.key.toString() }))
                logger.info("[GUI] Generated default glyph_widths.json")
            } catch (failure: Exception) {
                logger.warning("[GUI] Could not generate glyph_widths.json (no AWT font on this host?): $failure")
            }
        }
    }

    /**
     * The 384 `space_N` / `neg_N` PNGs and the working `default.json` written by the old bitmap
     * Magic Digit. No provider references them any more; left in `font/` they would ship as dead textures.
     */
    private fun removeObsoleteSpaceTextures(fontDir: Path) {
        if (!Files.isDirectory(fontDir)) return
        val obsolete = Regex("(space|neg)_\\d+\\.png|default\\.json")
        Files.list(fontDir).use { stream ->
            stream.filter { obsolete.matches(it.fileName.toString()) }.forEach(Files::delete)
        }
    }

    // ─── Default Texture Generators ─────────────────────────────────────────

    /** Creates a default GUI button: dark gray background with subtle border. */
    private fun createDefaultButtonPng(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        // Fill background
        g.color = java.awt.Color(80, 80, 80, 200)
        g.fillRect(0, 0, width, height)
        // Draw border
        g.color = java.awt.Color(60, 60, 60, 255)
        g.drawRect(0, 0, width - 1, height - 1)
        // Top highlight
        g.color = java.awt.Color(120, 120, 120, 255)
        g.drawLine(0, 0, width - 1, 0)
        g.dispose()
        return toPngBytes(img)
    }

    /** Creates a hover-state button: lighter background. */
    private fun createHoverButtonPng(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(100, 100, 100, 220)
        g.fillRect(0, 0, width, height)
        g.color = java.awt.Color(140, 140, 140, 255)
        g.drawRect(0, 0, width - 1, height - 1)
        g.dispose()
        return toPngBytes(img)
    }

    /** Creates a panel background: dark semi-transparent. */
    private fun createPanelBackgroundPng(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(20, 20, 25, 230)
        g.fillRect(0, 0, width, height)
        g.color = java.awt.Color(50, 50, 55, 255)
        g.drawRect(0, 0, width - 1, height - 1)
        g.dispose()
        return toPngBytes(img)
    }

    /** Creates a slot highlight: bright outline. */
    private fun createSlotHighlightPng(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(79, 195, 247, 180)
        g.drawRect(0, 0, width - 1, height - 1)
        g.dispose()
        return toPngBytes(img)
    }

    /** Creates a scroll arrow indicator. */
    private fun createScrollArrowPng(width: Int, height: Int, up: Boolean): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(200, 200, 200, 220)
        val cx = width / 2
        val cy = height / 2
        if (up) {
            // Up arrow
            g.fillPolygon(intArrayOf(cx, cx - 5, cx + 5), intArrayOf(cy - 4, cy + 4, cy + 4), 3)
        } else {
            // Down arrow
            g.fillPolygon(intArrayOf(cx, cx - 5, cx + 5), intArrayOf(cy + 4, cy - 4, cy - 4), 3)
        }
        g.dispose()
        return toPngBytes(img)
    }

    /** Creates a tilemap grid background. */
    private fun createTilemapGridPng(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color(30, 30, 35, 255)
        g.fillRect(0, 0, width, height)
        // Draw 18px grid lines
        g.color = java.awt.Color(60, 60, 65, 255)
        for (x in 0..width step 18) {
            g.drawLine(x, 0, x, height)
        }
        for (y in 0..height step 18) {
            g.drawLine(0, y, width, y)
        }
        g.dispose()
        return toPngBytes(img)
    }

    /** Creates a transparent space character PNG. */
    private fun createSpacePng(width: Int, height: Int): ByteArray {
        val img = BufferedImage(maxOf(width, 1), height, BufferedImage.TYPE_INT_ARGB)
        return toPngBytes(img)
    }

    private fun toPngBytes(image: BufferedImage): ByteArray {
        ByteArrayOutputStream().use { out ->
            ImageIO.write(image, "PNG", out)
            return out.toByteArray()
        }
    }
}
