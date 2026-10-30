package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.editor.assets.PngHeader
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** Pack files for the reader tests, written to a folder or a zip exactly as a pack plugin leaves them. */
internal object PackTestFixtures {

    /** A real 16 x 16 PNG, tinted so that two icons differ. */
    fun png(rgb: Int = 0x336699): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, 0xFF000000.toInt() or rgb) }, "png", it)
    }.toByteArray()

    /** A real, decodable square PNG of [side] pixels. */
    fun pngOfSide(side: Int): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB), "png", it)
    }.toByteArray()

    /** A PNG that announces 16 x 16 but whose image data is cut: what a protected `generated.zip` of ItemsAdder serves. */
    fun pngUndecodable(): ByteArray = png().copyOf(PngHeader.LENGTH + 4)

    /** A real PNG whose IHDR announces [width] x [height] (CRC not recomputed: the editor judges the header before decoding). */
    fun pngAnnouncing(width: Int, height: Int): ByteArray =
        png().copyOf(PngHeader.LENGTH).also { ByteBuffer.wrap(it).putInt(16, width).putInt(20, height) }

    /** The files of a CraftEngine-like pack: `default:cap` is a leather cap whose model lives in `minecraft`. */
    fun capPack(icon: ByteArray): Map<String, ByteArray> = mapOf(
        "assets/default/items/cap.json" to """{"model":{"type":"model","model":"item/custom/cap"}}""".toByteArray(),
        "assets/minecraft/models/item/custom/cap.json" to """{"parent":"item/generated","textures":{"layer0":"item/custom/cap"}}""".toByteArray(),
        "assets/minecraft/textures/item/custom/cap.png" to icon,
    )

    /**
     * Makes [link] point to [target]: a symbolic link, else on Windows (where that needs a privilege) a junction, which
     * needs none but leads to folders only. False when neither could be made: the caller skips its test, not passes it.
     */
    fun link(link: Path, target: Path): Boolean =
        runCatching { Files.createSymbolicLink(link, target) }.isSuccess ||
            (Files.isDirectory(target) && System.getProperty("os.name").startsWith("Windows") &&
                ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start()
                    .also { it.inputStream.readAllBytes() }.waitFor() == 0)

    fun writeFolder(root: Path, files: Map<String, ByteArray>): Path {
        files.forEach { (name, bytes) ->
            val file = root.resolve(name)
            Files.createDirectories(file.parent)
            Files.write(file, bytes)
        }
        return root
    }

    fun writeZip(zip: Path, files: Map<String, ByteArray>): Path {
        Files.createDirectories(zip.parent)
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            files.forEach { (name, bytes) ->
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return zip
    }
}
