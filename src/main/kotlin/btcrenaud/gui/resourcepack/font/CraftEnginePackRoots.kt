package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.resourcepack.PackPathGuard
import net.kyori.adventure.key.Key
import org.bukkit.Bukkit
import java.nio.file.Files
import java.nio.file.Path

/**
 * The CraftEngine resource packs on disk: where to read a texture or a font from.
 *
 * A common installation does not expose a single pack: each resource bundle carries its own under
 * `resources/<bundle>/resourcepack`. The two other shapes are kept for installations that produce
 * an aggregated pack. The first file found is authoritative, in root order.
 */
object CraftEnginePackRoots : AlphabetSource {

    /** CraftEngine resource pack roots, in order of preference. */
    fun roots(): List<Path> =
        roots(Bukkit.getPluginManager().getPlugin("CraftEngine")?.dataFolder?.toPath() ?: Path.of("plugins/CraftEngine"))

    /** The roots under [dataFolder], which the caller resolved earlier: no Bukkit call, so a Ktor thread may use it. */
    internal fun roots(dataFolder: Path): List<Path> {
        val roots = mutableListOf<Path>()

        val resources = dataFolder.resolve("resources")
        if (Files.isDirectory(resources)) {
            Files.list(resources).use { stream ->
                stream.map { it.resolve("resourcepack") }
                    .filter { Files.isDirectory(it) }
                    .forEach { roots.add(it) }
            }
        }

        for (candidate in listOf(dataFolder.resolve("resourcepack"), dataFolder.resolve("generated"))) {
            if (Files.isDirectory(candidate)) roots.add(candidate)
        }
        return roots
    }

    /** Texture `<namespace>:<path>` as `BitmapImage.file()` or a font provider declares it, or null. */
    fun readDeclaredTexture(declaredFile: String): ByteArray? = read(texturePath(declaredFile))

    override fun texture(file: String): ByteArray? = readDeclaredTexture(file)

    override fun font(key: Key): String? = read(fontPath(key))?.toString(Charsets.UTF_8)

    override fun fontStamp(key: Key): Long? = stamp(fontPath(key))

    override fun textureStamp(file: String): Long? = stamp(texturePath(file))

    private fun fontPath(key: Key) = "assets/${key.namespace()}/font/${key.value()}.json"

    private fun texturePath(declaredFile: String): String {
        val namespace = declaredFile.substringBefore(':', "minecraft")
        val relative = declaredFile.substringAfter(':').removeSuffix(".png")
        return "assets/$namespace/textures/$relative.png"
    }

    /** [relative] under the first root that holds it; refuses any path that would leave the root. */
    private fun locate(relative: String): Path? =
        roots().asSequence()
            .mapNotNull { PackPathGuard.resolveUnder(it, relative) }
            .firstOrNull { Files.isRegularFile(it) }

    private fun read(relative: String): ByteArray? = locate(relative)?.let { Files.readAllBytes(it) }

    /** Modification time and size of the file folded into one number; null if it no longer exists. */
    private fun stamp(relative: String): Long? =
        locate(relative)?.let { Files.getLastModifiedTime(it).toMillis() * 31 + Files.size(it) }
}
