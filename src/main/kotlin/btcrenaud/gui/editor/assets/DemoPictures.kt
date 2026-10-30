package btcrenaud.gui.editor.assets

import java.awt.image.BufferedImage
import kotlin.math.abs
import kotlin.math.max

/**
 * The pictures of the demo menus, drawn by this code like [VanillaTheme] (no pixel of any game texture):
 *  - `demo_frame`: a 26 x 26 nine-patch source with 8 px margins, four distinct corner gems, edges cut in 10 px
 *    tiles (a groove and a rivet each) and a checkered centre, so stretch, repeat and round each look different;
 *  - `demo_map`: a 256 x 160 sea chart (islands, forests, mountains, villages, a path, a treasure), scrolled in 2D;
 *  - `demo_skill_tree`: a 144 x 232 skill tree (unlocked, available and locked nodes), scrolled vertically.
 */
internal object DemoPictures {

    const val FRAME_SIZE = 26
    const val FRAME_MARGIN = 8
    const val MAP_WIDTH = 256
    const val MAP_HEIGHT = 160
    const val TREE_WIDTH = 144
    const val TREE_HEIGHT = 232

    fun frame(): BufferedImage = picture(FRAME_SIZE, FRAME_SIZE) {
        val last = FRAME_SIZE - 1
        rect(0, 0, FRAME_SIZE, FRAME_SIZE, OUTLINE)
        rect(1, 1, FRAME_SIZE - 2, FRAME_SIZE - 2, GOLD)
        rect(1, 1, FRAME_SIZE - 2, 1, GOLD_LIGHT)
        rect(1, 1, 1, FRAME_SIZE - 2, GOLD_LIGHT)
        rect(1, last - 1, FRAME_SIZE - 2, 1, GOLD_DARK)
        rect(last - 1, 1, 1, FRAME_SIZE - 2, GOLD_DARK)
        // Centre: 5 px checker, framed by a dark inner line on the margin.
        for (y in 0 until 10) for (x in 0 until 10) set(8 + x, 8 + y, if ((x / 5 + y / 5) % 2 == 0) WOOD else WOOD_LIGHT)
        rect(7, 7, 12, 1, OUTLINE); rect(7, 18, 12, 1, OUTLINE); rect(7, 7, 1, 12, OUTLINE); rect(18, 7, 1, 12, OUTLINE)
        // Edge tiles (10 px between the corners): a groove at the start of the tile, a rivet in its middle.
        rect(8, 1, 1, 6, GOLD_DARK); rect(8, 19, 1, 6, GOLD_DARK); rect(1, 8, 6, 1, GOLD_DARK); rect(19, 8, 6, 1, GOLD_DARK)
        for ((x, y) in listOf(12 to 3, 12 to 21, 3 to 12, 21 to 12)) rivet(x, y)
        // Corners: one gem colour each, never stretched.
        for ((corner, color) in listOf((2 to 2) to RUBY, (18 to 2) to EMERALD, (2 to 18) to SAPPHIRE, (18 to 18) to AMETHYST)) {
            rect(corner.first + 1, corner.second + 1, 4, 4, color)
            set(corner.first + 1, corner.second + 1, SHINE)
        }
    }

    fun map(): BufferedImage = picture(MAP_WIDTH, MAP_HEIGHT) {
        rect(0, 0, MAP_WIDTH, MAP_HEIGHT, SEA)
        for (x in 0 until MAP_WIDTH step 32) rect(x, 0, 1, MAP_HEIGHT, GRATICULE)
        for (y in 0 until MAP_HEIGHT step 32) rect(0, y, MAP_WIDTH, 1, GRATICULE)
        for (y in 6 until MAP_HEIGHT step 12) for (x in (y / 12 % 2) * 8 until MAP_WIDTH step 16) rect(x, y, 4, 1, WAVE)
        for ((grow, color) in listOf(4 to SHALLOW, 1 to SAND, 0 to GRASS)) {
            for (island in ISLANDS) ellipse(island[0], island[1], island[2] + grow, island[3] + grow, color)
        }
        polyline(listOf(70 to 42, 78 to 58, 72 to 74, 86 to 90, 96 to 100), 2, SEA)
        for ((x, y) in TREES) tree(x, y)
        for ((x, y) in MOUNTAINS) mountain(x, y)
        dotted(listOf(50 to 72, 110 to 70, 160 to 52, 196 to 58), PATH)
        dotted(listOf(196 to 58, 214 to 92, 205 to 122), PATH)
        for ((x, y) in VILLAGES) village(x, y)
        treasure(130, 134)
        compass(24, 134)
        rect(0, 0, MAP_WIDTH, 1, OUTLINE); rect(0, MAP_HEIGHT - 1, MAP_WIDTH, 1, OUTLINE)
        rect(0, 0, 1, MAP_HEIGHT, OUTLINE); rect(MAP_WIDTH - 1, 0, 1, MAP_HEIGHT, OUTLINE)
    }

    fun skillTree(): BufferedImage = picture(TREE_WIDTH, TREE_HEIGHT) {
        rect(0, 0, TREE_WIDTH, TREE_HEIGHT, NIGHT)
        for (y in 4 until TREE_HEIGHT step 8) for (x in 4 until TREE_WIDTH step 8) set(x, y, NIGHT_DOT)
        for ((from, to) in TREE_LINKS) {
            val a = TREE_NODES[from]
            val b = TREE_NODES[to]
            val color = when {
                a.state == UNLOCKED && b.state == UNLOCKED -> GOLD_RING
                a.state == UNLOCKED && b.state == AVAILABLE -> BLUE_RING
                else -> GREY_RING
            }
            polyline(listOf(a.x to a.y, b.x to b.y), 3, color)
        }
        TREE_NODES.forEachIndexed { index, node -> node(node, ICONS[index % ICONS.size]) }
    }

    // ─── Shapes ──────────────────────────────────────────────────────────────────────────────────

    private fun Raster.rivet(x: Int, y: Int) {
        rect(x, y, 2, 2, GOLD_DARK)
        set(x, y, SHINE)
    }

    private fun Raster.tree(x: Int, y: Int) {
        ellipse(x, y, 3, 3, FOREST)
        rect(x - 2, y + 2, 5, 1, FOREST_DARK)
    }

    private fun Raster.mountain(x: Int, y: Int) {
        for (row in 0 until 10) {
            val half = row * 6 / 10
            for (dx in -half..half) set(x + dx, y + row, if (row < 3) SNOW else if (dx <= 0) ROCK else ROCK_DARK)
        }
    }

    private fun Raster.village(x: Int, y: Int) {
        rect(x - 2, y, 5, 4, HOUSE)
        for (row in 0 until 3) rect(x - row, y - 3 + row, 1 + 2 * row, 1, ROOF)
    }

    private fun Raster.treasure(x: Int, y: Int) {
        for (d in -3..3) {
            rect(x + d, y + d, 2, 1, TREASURE)
            rect(x + d, y - d, 2, 1, TREASURE)
        }
    }

    private fun Raster.compass(x: Int, y: Int) {
        ellipse(x, y, 11, 11, COMPASS_RIM)
        ellipse(x, y, 10, 10, COMPASS_FACE)
        for (d in 0..8) {
            val half = (8 - d) / 3
            rect(x - half, y - d, 2 * half + 1, 1, NORTH)
            rect(x - half, y + d, 2 * half + 1, 1, OUTLINE)
            rect(x + d, y - half, 1, 2 * half + 1, OUTLINE)
            rect(x - d, y - half, 1, 2 * half + 1, OUTLINE)
        }
    }

    private fun Raster.node(node: TreeNode, icon: List<String>) {
        val (ring, fill, ink) = when (node.state) {
            UNLOCKED -> Triple(GOLD_RING, GOLD_FILL, GOLD_INK)
            AVAILABLE -> Triple(BLUE_RING, BLUE_FILL, BLUE_INK)
            else -> Triple(GREY_RING, GREY_FILL, GREY_INK)
        }
        ellipse(node.x, node.y, node.radius, node.radius, ring)
        ellipse(node.x, node.y, node.radius - 2, node.radius - 2, fill)
        icon.forEachIndexed { row, line -> line.forEachIndexed { column, c -> if (c == '#') set(node.x - 3 + column, node.y - 3 + row, ink) } }
    }

    private fun Raster.dotted(points: List<Pair<Int, Int>>, color: Int) {
        var step = 0
        points.zipWithNext { (x0, y0), (x1, y1) ->
            line(x0, y0, x1, y1) { x, y -> if (step++ % 4 < 2) rect(x, y, 2, 2, color) }
        }
    }

    private fun Raster.polyline(points: List<Pair<Int, Int>>, width: Int, color: Int) {
        points.zipWithNext { (x0, y0), (x1, y1) -> line(x0, y0, x1, y1) { x, y -> rect(x - width / 2, y - width / 2, width, width, color) } }
    }

    /** Bresenham: every point of the segment, ends included. */
    private fun line(x0: Int, y0: Int, x1: Int, y1: Int, plot: (Int, Int) -> Unit) {
        val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceAtLeast(1)
        for (i in 0..steps) plot(x0 + (x1 - x0) * i / steps, y0 + (y1 - y0) * i / steps)
    }

    // ─── Content ─────────────────────────────────────────────────────────────────────────────────

    /** Islands of the map: centre x, centre y, radius x, radius y (several ellipses make one island). */
    private val ISLANDS = listOf(
        intArrayOf(60, 60, 42, 28), intArrayOf(90, 82, 28, 20), intArrayOf(40, 92, 20, 14),
        intArrayOf(190, 44, 34, 22), intArrayOf(214, 66, 22, 18),
        intArrayOf(204, 124, 24, 13), intArrayOf(130, 134, 11, 8),
    )
    private val TREES = listOf(36 to 50, 44 to 44, 52 to 52, 40 to 62, 30 to 72, 96 to 74, 104 to 82, 92 to 88, 48 to 96, 222 to 120, 196 to 128)
    private val MOUNTAINS = listOf(178 to 30, 192 to 36, 206 to 28, 218 to 56)
    private val VILLAGES = listOf(50 to 72, 110 to 70, 196 to 58, 205 to 122)

    private const val UNLOCKED = 0
    private const val AVAILABLE = 1
    private const val LOCKED = 2

    private data class TreeNode(val x: Int, val y: Int, val state: Int, val radius: Int = 10)

    private val TREE_NODES = listOf(
        TreeNode(72, 20, UNLOCKED),
        TreeNode(40, 60, UNLOCKED), TreeNode(104, 60, UNLOCKED),
        TreeNode(24, 100, UNLOCKED), TreeNode(72, 100, UNLOCKED), TreeNode(120, 100, AVAILABLE),
        TreeNode(24, 140, AVAILABLE), TreeNode(72, 140, AVAILABLE), TreeNode(120, 140, LOCKED),
        TreeNode(48, 180, LOCKED), TreeNode(96, 180, LOCKED),
        TreeNode(72, 214, LOCKED, radius = 12),
    )
    private val TREE_LINKS = listOf(0 to 1, 0 to 2, 1 to 3, 1 to 4, 2 to 4, 2 to 5, 3 to 6, 4 to 7, 5 to 8, 6 to 9, 7 to 9, 7 to 10, 8 to 10, 9 to 11, 10 to 11)

    /** 7 x 7 icons: sword, shield, heart, star, flask, bolt. */
    private val ICONS = listOf(
        listOf("......#", ".....#.", "....#..", ".#.#...", "..#....", ".#.#...", "#......"),
        listOf("#######", "#.....#", "#.....#", "#.....#", ".#...#.", "..#.#..", "...#..."),
        listOf(".##.##.", "#######", "#######", ".#####.", "..###..", "...#...", "......."),
        listOf("...#...", "...#...", "#######", ".#####.", "..###..", ".##.##.", "#.....#"),
        listOf("..###..", "...#...", "...#...", "..###..", ".#####.", "#######", ".#####."),
        listOf("....##.", "...##..", "..##...", ".######", "...##..", "..##...", ".##...."),
    )

    // ─── Palette ─────────────────────────────────────────────────────────────────────────────────

    private val OUTLINE = argb(0x2B1D0E)
    // Dark bronze: the text validator averages a nine-patch's whole source, and white text must stay above 4.5:1 on it.
    private val GOLD = argb(0x8C6A2E)
    private val GOLD_LIGHT = argb(0xC8A040)
    private val GOLD_DARK = argb(0x5A4318)
    private val WOOD = argb(0x4A3520)
    private val WOOD_LIGHT = argb(0x6A4E30)
    private val SHINE = argb(0xFFFFFF)
    private val RUBY = argb(0xD03030)
    private val EMERALD = argb(0x30A040)
    private val SAPPHIRE = argb(0x3070D0)
    private val AMETHYST = argb(0x9040C0)
    private val SEA = argb(0x3A6FB0)
    private val GRATICULE = argb(0x4A7FC0)
    private val WAVE = argb(0x6A9AD8)
    private val SHALLOW = argb(0x6FA8DC)
    private val SAND = argb(0xE6D59A)
    private val GRASS = argb(0x6AA84F)
    private val FOREST = argb(0x3D7A2E)
    private val FOREST_DARK = argb(0x2C5A21)
    private val ROCK = argb(0x8C8C8C)
    private val ROCK_DARK = argb(0x6E6E6E)
    private val SNOW = argb(0xF0F0F0)
    private val HOUSE = argb(0xA0522D)
    private val ROOF = argb(0xC0392B)
    private val PATH = argb(0x7A3B1E)
    private val TREASURE = argb(0xD02020)
    private val COMPASS_RIM = argb(0x2B2B2B)
    private val COMPASS_FACE = argb(0xF0E6C8)
    private val NORTH = argb(0xC03030)
    private val NIGHT = argb(0x22252E)
    private val NIGHT_DOT = argb(0x30343F)
    private val GOLD_RING = argb(0xF2C14E)
    private val GOLD_FILL = argb(0x7A5A12)
    private val GOLD_INK = argb(0xFFF2C0)
    private val BLUE_RING = argb(0x6FA8F0)
    private val BLUE_FILL = argb(0x23406A)
    private val BLUE_INK = argb(0xD8E8FF)
    private val GREY_RING = argb(0x5A5F6E)
    private val GREY_FILL = argb(0x3A3E48)
    private val GREY_INK = argb(0x8A8F9A)

    private fun argb(rgb: Int): Int = (0xFF shl 24) or rgb

    private class Raster(val target: BufferedImage) {
        fun set(x: Int, y: Int, color: Int) {
            if (x in 0 until target.width && y in 0 until target.height) target.setRGB(x, y, color)
        }

        fun rect(x: Int, y: Int, width: Int, height: Int, color: Int) {
            for (yy in y until y + height) for (xx in x until x + width) set(xx, yy, color)
        }

        fun ellipse(cx: Int, cy: Int, rx: Int, ry: Int, color: Int) {
            for (y in -ry..ry) for (x in -rx..rx) {
                if (x.toLong() * x * ry * ry + y.toLong() * y * rx * rx <= rx.toLong() * rx * ry * ry) set(cx + x, cy + y, color)
            }
        }
    }

    private fun picture(width: Int, height: Int, draw: Raster.() -> Unit): BufferedImage =
        BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { Raster(it).draw() }
}
