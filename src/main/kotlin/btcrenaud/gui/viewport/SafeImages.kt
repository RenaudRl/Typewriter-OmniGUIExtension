package btcrenaud.gui.viewport

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/** Decoding of an image coming from a pack or a page: the dimensions are read BEFORE the pixels are allocated. */
object SafeImages {

    /**
     * The image of [bytes], or null if it is unreadable or a side exceeds [maxSide].
     *
     * `ImageIO.read` allocates the size the header announces: a PNG of a few bytes announcing
     * 60000 x 60000 would claim 14 GB. The reader gives the size without decoding.
     */
    fun read(bytes: ByteArray, maxSide: Int): BufferedImage? = runCatching {
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                if (reader.getWidth(0) !in 1..maxSide || reader.getHeight(0) !in 1..maxSide) return null
                reader.read(0)
            } finally {
                reader.dispose()
            }
        }
    }.getOrNull()
}
