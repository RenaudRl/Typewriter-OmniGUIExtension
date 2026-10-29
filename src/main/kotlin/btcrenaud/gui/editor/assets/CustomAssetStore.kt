package btcrenaud.gui.editor.assets

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.Properties

/**
 * Disk of the images imported from the editor: `<assetsDir>/custom/<name>.png`.
 *
 * The name becomes a texture id (`standalone:custom/<name>`), so it must pass [TextureIds]: lowercase letters, digits,
 * `_` and `-`. An uppercase letter or a space made the provider ignore the texture (and otherwise dropped the whole
 * font of the pack).
 *
 * Normalisation makes different names (`a b`, `a_b`, `A_B`) converge on one file. The original name is therefore noted
 * in `custom-origins.properties` (outside `custom/`, which goes into the pack): sending the same name replaces the
 * image, another name that would land on the same file is refused instead of overwriting someone else's image. A file
 * with no trace (imported before this registry) is deemed to come from the name it bears.
 *
 * A PNG is judged on its first [PngHeader.LENGTH] bytes only (signature, `IHDR`, at most [PngHeader.MAX_SIDE] pixels a
 * side): nothing is decoded here. Does not log: the caller has the engine logger, which tests do not.
 */
internal class CustomAssetStore(val assetsDir: Path) {

    enum class Reason { TOO_LARGE, NOT_PNG, BAD_DIMENSIONS, INVALID_NAME, NAME_COLLISION, IO_ERROR }

    sealed interface Result {
        /** [storedBytes]: size written to disk, after sanitising (can be below the size received). */
        data class Stored(val file: Path, val safeName: String, val storedBytes: Int) : Result
        data class Rejected(val reason: Reason, val detail: String) : Result
    }

    val customDir: Path get() = assetsDir.resolve("custom")

    private val originsFile: Path get() = assetsDir.resolve(ORIGINS_FILE)

    @Synchronized
    fun store(name: String, bytes: ByteArray): Result {
        if (bytes.size > MAX_ASSET_SIZE_BYTES) {
            return Result.Rejected(Reason.TOO_LARGE, "exceeds 5 MiB size limit (${bytes.size} bytes)")
        }
        val size = PngHeader.dimensions(bytes) ?: return Result.Rejected(Reason.NOT_PNG, "no PNG signature followed by an IHDR chunk")
        if (!size.withinLimits) {
            return Result.Rejected(Reason.BAD_DIMENSIONS, "${size.width} x ${size.height} pixels, at most ${PngHeader.MAX_SIDE} x ${PngHeader.MAX_SIDE}")
        }
        // What is written is the cleaned image: no text, profile or Exif chunk reaches the disk or the pack.
        val clean = PngHeader.sanitized(bytes)
            ?: return Result.Rejected(Reason.NOT_PNG, "a chunk is malformed or an unknown critical one, or data follows IEND")

        val safeName = normalize(name)
        if (!TextureIds.isValid("minecraft:gui/custom/$safeName.png")) {
            return Result.Rejected(Reason.INVALID_NAME, "'$name' gives the invalid texture id '$safeName'")
        }

        return runCatching {
            Files.createDirectories(customDir)
            val file = customDir.resolve("$safeName.png")
            val origins = readOrigins()
            if (!origins.containsKey(safeName)) {
                legacyFileDifferingByCase(safeName)?.let { legacy ->
                    return Result.Rejected(
                        Reason.NAME_COLLISION,
                        "'$legacy' (no recorded origin) is the same file as '$safeName.png' on a case-insensitive " +
                            "filesystem; delete or rename it first",
                    )
                }
            }
            if (Files.exists(file)) {
                val existingOrigin = origins.getProperty(safeName, safeName)
                if (existingOrigin != name) {
                    return Result.Rejected(
                        Reason.NAME_COLLISION,
                        "'$name' and '$existingOrigin' both give '$safeName'; the existing image was kept",
                    )
                }
            }
            writeAtomically(file, clean)
            origins.setProperty(safeName, name)
            writeOrigins(origins)
            Result.Stored(file, safeName, clean.size)
        }.getOrElse { Result.Rejected(Reason.IO_ERROR, "${it.javaClass.simpleName}: ${it.message}") }
    }

    /**
     * Next to [file] first (same folder, so the same filesystem), then moved over it in one step: a reader (the pack
     * build, the preview route) never sees half an image, and a failed write leaves the previous one. The temporary
     * name ends in `.tmp`, which the pack never copies.
     */
    private fun writeAtomically(file: Path, bytes: ByteArray) {
        val temporary = Files.createTempFile(file.parent, ".upload-", ".tmp")
        try {
            Files.write(temporary, bytes)
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    fun listAssets(): List<Path> {
        if (!Files.isDirectory(customDir)) return emptyList()
        return Files.list(customDir).use { stream ->
            stream
                .filter { it.fileName.toString().endsWith(".png") }
                .sorted { a, b -> a.fileName.compareTo(b.fileName) }
                .toList()
        }
    }

    fun getAsset(name: String): ByteArray? {
        val file = customDir.resolve("${normalize(name)}.png")
        return if (Files.isRegularFile(file)) Files.readAllBytes(file) else null
    }

    @Synchronized
    fun deleteAsset(name: String): Boolean {
        val safeName = normalize(name)
        val deleted = Files.deleteIfExists(customDir.resolve("$safeName.png"))
        if (deleted) {
            val origins = readOrigins()
            if (origins.remove(safeName) != null) writeOrigins(origins)
        }
        return deleted
    }

    /**
     * The name of a file of `custom/` that differs from `<safeName>.png` only by case (imported before names were
     * lowercased): on a case-insensitive filesystem, writing it would replace that image with no trace of its origin.
     */
    private fun legacyFileDifferingByCase(safeName: String): String? {
        val expected = "$safeName.png"
        if (!Files.isDirectory(customDir)) return null
        return Files.list(customDir).use { stream ->
            stream.map { it.fileName.toString() }
                .filter { it != expected && it.equals(expected, ignoreCase = true) }
                .findFirst()
                .orElse(null)
        }
    }

    private fun readOrigins(): Properties = Properties().apply {
        if (Files.isRegularFile(originsFile)) {
            Files.newBufferedReader(originsFile, StandardCharsets.UTF_8).use { load(it) }
        }
    }

    private fun writeOrigins(origins: Properties) {
        Files.newBufferedWriter(originsFile, StandardCharsets.UTF_8).use { origins.store(it, null) }
    }

    companion object {
        /** Maximum size of an uploaded image (5 MiB). */
        const val MAX_ASSET_SIZE_BYTES = 5 * 1024 * 1024

        private const val ORIGINS_FILE = "custom-origins.properties"
        private val NOT_ID_CHAR = Regex("[^a-z0-9_-]")

        /** File name (without `.png`) of an image imported under [name]. */
        fun normalize(name: String): String =
            name.lowercase(Locale.ROOT).replace(NOT_ID_CHAR, "_").take(64)
    }
}
