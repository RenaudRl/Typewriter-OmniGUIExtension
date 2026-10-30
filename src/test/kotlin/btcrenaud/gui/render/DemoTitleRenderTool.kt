package btcrenaud.gui.render

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.io.path.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Off-client render of every demo title, one PNG per menu and view: the title composed by the client's rules
 * over a container, a red tick above the container at the x each layer's author chose.
 *
 * A tool, not a check: it does nothing unless `OMNIGUI_RENDER_OUT` names the output folder.
 *   - `OMNIGUI_RENDER_PACK`: a generated pack zip to read the fonts and textures from (e.g. the server's
 *     `plugins/Typewriter/gui/packs/gui-pack.zip`); default: the pack this build assembles for the demo.
 *   - `OMNIGUI_CLIENT_JAR`: a client jar (local only, read in place, never copied): the vanilla text and the
 *     `generic_54` background are drawn from it, and the advance table of [VanillaSheets] is checked against it.
 * Run: `$env:OMNIGUI_RENDER_OUT='...'; .\gradlew.bat test --offline --rerun --tests "btcrenaud.gui.render.DemoTitleRenderTool"`
 * The positions found go to `report.txt` next to the PNGs.
 */
class DemoTitleRenderTool {

    @Test
    fun `render the demo titles`() {
        val out = System.getenv("OMNIGUI_RENDER_OUT")?.takeIf { it.isNotBlank() }?.let(::Path) ?: return
        EngineLoggerStub.install()
        Files.createDirectories(out)
        val jar = System.getenv("OMNIGUI_CLIENT_JAR")?.takeIf { it.isNotBlank() }?.let(::ZipFile)
        val zip = System.getenv("OMNIGUI_RENDER_PACK")?.takeIf { it.isNotBlank() }?.let(::ZipFile)
        val dir = createTempDirectory("omnigui-demo-render")
        try {
            val content = DemoTitles.assemble(dir)
            val files: (String) -> ByteArray? = if (zip == null) content.files::get else { path -> zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { it.readBytes() } } }
            val renderer = ClientTitleRenderer(ClientFonts(files, VanillaSheets(jar)))
            val report = StringBuilder("pack: ${zip?.name ?: "assembled by this build"}\nclient jar: ${jar?.name ?: "none"}\n")
            jar?.let { report.append(checkVanillaTable(it)) }
            for (scope in DemoTitles.menus.flatMap(DemoTitles::scopes)) {
                val placed = renderer.layout(DemoTitles.resolve(scope.title, content))
                val problems = DemoTitles.mismatches(scope, placed)
                report.append("\n[${scope.name}] ${if (problems.isEmpty()) "OK" else "${problems.size} off"}\n")
                problems.forEach { report.append("  $it\n") }
                ImageIO.write(upscale(draw(scope, placed, renderer, jar)), "png", out.resolve("${scope.name}.png").toFile())
            }
            Files.writeString(out.resolve("report.txt"), report)
        } finally {
            dir.toFile().deleteRecursively()
            jar?.close()
            zip?.close()
        }
    }

    private fun draw(scope: TitleScope, placed: List<PlacedGlyph>, renderer: ClientTitleRenderer, jar: ZipFile?): BufferedImage {
        val rows = chestRows(scope.containerType)
        val width = if (scope.containerType == "MERCHANT") MERCHANT_WIDTH else CONTAINER_WIDTH
        val height = if (rows != null) rows * SLOT + CHEST_TOP + INVENTORY_HEIGHT else OTHER_HEIGHT
        val canvas = BufferedImage(width + 2 * MARGIN, height + 2 * MARGIN, BufferedImage.TYPE_INT_ARGB)
        fill(canvas, 0, 0, canvas.width, canvas.height, BACKDROP)
        val generic = jar?.getEntry("assets/minecraft/textures/gui/container/generic_54.png")?.let { e -> jar.getInputStream(e).use(ImageIO::read) }
        if (rows != null && generic != null) {
            copy(generic, 0, 0, canvas, MARGIN, MARGIN, CONTAINER_WIDTH, rows * SLOT + CHEST_TOP)
            copy(generic, 0, GENERIC_INVENTORY_Y, canvas, MARGIN, MARGIN + rows * SLOT + CHEST_TOP, CONTAINER_WIDTH, INVENTORY_HEIGHT)
        } else {
            drawPanel(canvas, width, height, rows)
        }
        val origin = DemoTitles.originX(scope.containerType)
        renderer.paint(placed, canvas, MARGIN, MARGIN, origin, TITLE_Y)
        for (layer in scope.layers) fill(canvas, MARGIN + layer.get("x").asInt, MARGIN - TICK, 1, TICK - 1, TICK_COLOR)
        return canvas
    }

    private fun drawPanel(canvas: BufferedImage, width: Int, height: Int, rows: Int?) {
        fill(canvas, MARGIN, MARGIN, width, height, PANEL_EDGE)
        fill(canvas, MARGIN + 1, MARGIN + 1, width - 2, height - 2, PANEL)
        val slotRows = (0 until (rows ?: 0)).map { CHEST_TOP + it * SLOT } +
            if (rows != null) (0 until 3).map { rows * SLOT + CHEST_TOP + INVENTORY_TOP + it * SLOT } + (rows * SLOT + CHEST_TOP + HOTBAR_TOP) else emptyList()
        for (y in slotRows) for (column in 0 until 9) {
            fill(canvas, MARGIN + SLOT_X + column * SLOT, MARGIN + y, SLOT, SLOT, SLOT_EDGE)
            fill(canvas, MARGIN + SLOT_X + column * SLOT + 1, MARGIN + y + 1, SLOT - 2, SLOT - 2, SLOT_INSIDE)
        }
    }

    /** Every cell of the three vanilla sheets measured in the jar against the table used without it. */
    private fun checkVanillaTable(jar: ZipFile): String {
        val sheets = VanillaSheets(jar)
        val wrong = mutableListOf<String>()
        var cells = 0
        val seen = HashSet<Int>()
        for (provider in VanillaAlphabet.alphabet.providers.map { it.asJsonObject }.filter { it.get("type").asString == "bitmap" }) {
            val image = sheets.image(provider.get("file").asString) ?: error("${provider.get("file")} not in the jar")
            val rows = provider.getAsJsonArray("chars").map { it.asString.codePoints().toArray() }
            val height = provider.get("height")?.asInt ?: 8
            rows.forEachIndexed { row, codepoints ->
                codepoints.forEachIndexed { column, codepoint ->
                    if (codepoint == 0 || !seen.add(codepoint)) return@forEachIndexed
                    cells++
                    val measured = BitmapGlyphWidth.metrics(image, rows.size, codepoints.size, height, row, column).advance
                    if (measured != sheets.advance(codepoint)) wrong += "U+%04X jar %d table %s".format(codepoint, measured, sheets.advance(codepoint))
                }
            }
        }
        assertEquals(emptyList(), wrong, "vanilla advance table")
        return "vanilla table checked against the jar: $cells cells, 0 difference\n"
    }

    private fun chestRows(containerType: String): Int? = Regex("CHEST_(\\d)_ROW").matchEntire(containerType)?.groupValues?.get(1)?.toInt()
        ?: if (containerType in setOf("BARREL", "SHULKER_BOX")) 3 else null

    private fun copy(source: BufferedImage, sx: Int, sy: Int, target: BufferedImage, tx: Int, ty: Int, width: Int, height: Int) {
        for (y in 0 until height) for (x in 0 until width) ClientTitleRenderer.blend(target, tx + x, ty + y, source.getRGB(sx + x, sy + y))
    }

    private fun fill(canvas: BufferedImage, x: Int, y: Int, width: Int, height: Int, argb: Int) {
        for (dy in 0 until height) for (dx in 0 until width) ClientTitleRenderer.blend(canvas, x + dx, y + dy, argb)
    }

    private fun upscale(image: BufferedImage): BufferedImage {
        val big = BufferedImage(image.width * SCALE, image.height * SCALE, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until big.height) for (x in 0 until big.width) big.setRGB(x, y, image.getRGB(x / SCALE, y / SCALE))
        return big
    }

    private companion object {
        const val SCALE = 3
        const val MARGIN = 40
        const val CONTAINER_WIDTH = 176
        const val MERCHANT_WIDTH = 276
        const val OTHER_HEIGHT = 166
        const val SLOT = 18
        const val SLOT_X = 7
        const val CHEST_TOP = 17
        const val INVENTORY_HEIGHT = 96
        const val INVENTORY_TOP = 13
        const val HOTBAR_TOP = 71
        const val GENERIC_INVENTORY_Y = 126
        const val TITLE_Y = 6
        const val TICK = 6
        const val BACKDROP = 0xFF2B3442.toInt()
        const val PANEL = 0xFFC6C6C6.toInt()
        const val PANEL_EDGE = 0xFF000000.toInt()
        const val SLOT_EDGE = 0xFF373737.toInt()
        const val SLOT_INSIDE = 0xFF8B8B8B.toInt()
        const val TICK_COLOR = 0xFFFF3030.toInt()
    }
}
