package btcrenaud.gui.resourcepack.adapters

import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.SheetGrid
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * Measures the `bitmap` glyphs a pack plugin declares, cell by cell, as the client does ([BitmapGlyphWidth]).
 * Shared by the adapters that read the declarations of their plugin; reads textures, so never from a game thread.
 */
internal object BitmapGlyphScan {

    /**
     * One bitmap texture: [file] as `<namespace>:<path>`, drawn at [height] GUI pixels; [cells] holds the codepoint of
     * every cell by row then column, 0 for an empty one. Every row has as many cells as the texture has columns.
     */
    class Declaration(val id: String, val name: String, val file: String, val height: Int, val cells: List<List<Int>>) {
        val grid = SheetGrid(rows = cells.size.coerceAtLeast(1), columns = (cells.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1))
    }

    /** A texture that was read, with the cut of its cells. */
    class ScannedFile(val file: String, val grid: SheetGrid)

    /** [unreadable]: declarations left out because their texture could not be read. */
    class Result(val glyphs: List<GlyphInfo>, val files: Map<String, ScannedFile>, val unreadable: Int)

    /** An image whose texture is unreadable is left out: measuring it with a guess would shift the whole line it sits in. */
    fun scan(declarations: List<Declaration>, readTexture: (String) -> ByteArray?): Result {
        val glyphs = ArrayList<GlyphInfo>()
        val files = HashMap<String, ScannedFile>()
        var unreadable = 0
        for (declaration in declarations) {
            val bitmap = runCatching { readTexture(declaration.file)?.let { ImageIO.read(ByteArrayInputStream(it)) } }.getOrNull()
            if (bitmap == null) {
                unreadable++
                continue
            }
            val grid = declaration.grid
            files[declaration.id] = ScannedFile(declaration.file, grid)
            for ((row, cells) in declaration.cells.withIndex()) for ((column, codepoint) in cells.withIndex()) {
                // Only the base plane fits GlyphInfo.unicode; an empty cell has no codepoint.
                if (codepoint <= 0 || codepoint > Char.MAX_VALUE.code || Character.isSurrogate(codepoint.toChar())) continue
                val metrics = BitmapGlyphWidth.metrics(bitmap, grid.rows, grid.columns, declaration.height, row, column)
                glyphs += GlyphInfo(
                    id = if (row == 0 && column == 0) declaration.id else "${declaration.id}:$row:$column",
                    name = declaration.name,
                    path = declaration.file,
                    unicode = codepoint.toChar(),
                    width = metrics.drawnWidth,
                    height = declaration.height,
                    advance = metrics.advance,
                )
            }
        }
        return Result(glyphs, files, unreadable)
    }
}
