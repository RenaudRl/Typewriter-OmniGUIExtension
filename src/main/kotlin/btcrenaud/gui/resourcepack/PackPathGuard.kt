package btcrenaud.gui.resourcepack

import java.nio.file.Path

/**
 * Path guard for resource pack providers: a relative path coming from outside (editor request,
 * pack declaration) must never designate a file outside the pack root.
 */
object PackPathGuard {

    /**
     * [relative] resolved under [root], or null if it would escape it or is not a safe relative path.
     *
     * Refuses `..` segments, `\` separators, absolute paths (`/x`, `C:\x`, `C:x`) and characters
     * Windows forbids: a prefix test alone lets a `..` that falls back into the root through,
     * and `Path.resolve` returns an absolute path as is.
     */
    fun resolveUnder(root: Path, relative: String): Path? {
        if (relative.isEmpty() || relative.startsWith("/")) return null
        if (relative.any { it == '\\' || it == ':' || it == '\u0000' }) return null
        if (relative.split('/').any { it == ".." }) return null
        return runCatching {
            val base = root.toAbsolutePath().normalize()
            base.resolve(relative).normalize().takeIf { it != base && it.startsWith(base) }
        }.getOrNull()
    }

    /** True if [file], symbolic links resolved, is under [root]: a link dropped in a pack leads nowhere else. */
    fun staysUnder(root: Path, file: Path): Boolean =
        runCatching { file.toRealPath().startsWith(root.toRealPath()) }.getOrDefault(false)
}
