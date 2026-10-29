package btcrenaud.gui.editor.assets

import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** End to end: a page on disk, a source texture from a provider, a derived texture written under `ninepatch/`. */
class NinePatchGenerateTest {

    private val root: Path = createTempDirectory("ninepatch-test")
    private val warnings = mutableListOf<String>()

    @AfterTest
    fun cleanUp() {
        root.toFile().deleteRecursively()
    }

    private fun png(size: Int): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB), "PNG", it)
    }.toByteArray()

    private fun registry(texture: ByteArray) = ResourcePackRegistry().apply {
        register(object : ResourcePackProvider {
            override val providerId = "test"
            override val displayName = "test"
            override val priority = 1
            override fun isAvailable() = true
            override fun getGlyphs(): Collection<GlyphInfo> = emptyList()
            override fun getGlyphTexture(glyphId: String): ByteArray? = texture.takeIf { glyphId == "minecraft:gui/a.png" }
            override fun getGlyphWidths(): Map<Int, Int> = emptyMap()
            override fun getAssets(): Collection<AssetInfo> = emptyList()
        })
    }

    private fun pagesWith(layer: JsonObject): Path {
        val pages = root.resolve("pages").also(Files::createDirectories)
        val page = JsonObject().apply {
            add("entries", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("id", "menu_a")
                    add("_visual_layers", JsonArray().apply { add(layer) })
                })
            })
        }
        Files.writeString(pages.resolve("page.json"), page.toString())
        return pages
    }

    private fun layer(width: Int, height: Int) = JsonObject().apply {
        addProperty("type", "ninepatch")
        addProperty("src", "minecraft:gui/a.png")
        addProperty("width", width)
        addProperty("height", height)
    }

    @Test
    fun `writes the derived texture named by its key`() {
        val layer = layer(20, 12)
        val written = NinePatchAssetGenerator.generate(root.resolve("assets"), registry(png(16)), pagesWith(layer), warnings::add)

        assertEquals(1, written)
        val file = root.resolve("assets/ninepatch/${NinePatchAssetGenerator.key(layer)}.png")
        assertTrue(Files.isRegularFile(file))
        val image = ImageIO.read(file.toFile())
        assertEquals(20, image.width)
        assertEquals(12, image.height)
    }

    @Test
    fun `F11 - a layer over the size bound writes nothing`() {
        val written = NinePatchAssetGenerator.generate(root.resolve("assets"), registry(png(16)), pagesWith(layer(1025, 12)), warnings::add)
        assertEquals(0, written)
        assertTrue(warnings.single().contains("too large"), warnings.toString())
    }

    @Test
    fun `F11 - a source texture over the size bound writes nothing`() {
        val written = NinePatchAssetGenerator.generate(root.resolve("assets"), registry(png(1025)), pagesWith(layer(20, 12)), warnings::add)
        assertEquals(0, written)
        assertTrue(warnings.single().contains("larger than"), warnings.toString())
    }

    private fun writePage(pages: Path, name: String, vararg layers: JsonObject) {
        val page = JsonObject().apply {
            add("entries", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("id", "menu_$name")
                    add("_visual_layers", JsonArray().apply { layers.forEach { add(it) } })
                })
            })
        }
        Files.writeString(pages.resolve("$name.json"), page.toString())
    }

    private fun generate(pages: Path) =
        NinePatchAssetGenerator.generate(root.resolve("assets"), registry(png(16)), pages, warnings::add)

    @Test
    fun `an unreadable page is reported and skipped, the other pages are generated`() {
        val pages = root.resolve("pages").also(Files::createDirectories)
        Files.writeString(pages.resolve("a_broken.json"), "{ not json")
        writePage(pages, "b_good", layer(20, 12))

        assertEquals(1, generate(pages))
        assertTrue(warnings.any { it.contains("a_broken.json") }, warnings.toString())
    }

    @Test
    fun `margins that are not an object do not stop the other layers`() {
        val pages = root.resolve("pages").also(Files::createDirectories)
        val arrayInsets = layer(20, 12).apply { add("ninePatchInsets", JsonArray()) }
        val nullInsets = layer(24, 12).apply { add("ninePatchInsets", JsonNull.INSTANCE) }
        writePage(pages, "page", arrayInsets, nullInsets, layer(28, 12))

        assertEquals(3, generate(pages))
    }

    @Test
    fun `a null mode does not stop the other layers`() {
        val pages = root.resolve("pages").also(Files::createDirectories)
        val nullMode = layer(20, 12).apply {
            add("ninePatchEdgeMode", JsonNull.INSTANCE)
            add("ninePatchCenterMode", JsonNull.INSTANCE)
        }
        writePage(pages, "page", nullMode, layer(28, 12))

        assertEquals(2, generate(pages))
    }

    @Test
    fun `a zero size is refused without stopping the other layers`() {
        val pages = root.resolve("pages").also(Files::createDirectories)
        writePage(pages, "page", layer(0, 12), layer(20, 0), layer(28, 12))

        assertEquals(1, generate(pages))
        assertEquals(2, warnings.count { it.contains("positive size") }, warnings.toString())
    }

    @Test
    fun `no pages directory - nothing to do`() {
        assertEquals(0, NinePatchAssetGenerator.generate(root.resolve("assets"), registry(png(16)), root.resolve("missing"), warnings::add))
    }
}
