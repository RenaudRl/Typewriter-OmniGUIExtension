package btcrenaud.gui

/**
 * Centralized constants shared across the GUI extension.
 *
 * Avoids duplication of magic numbers (pack_format, ports, etc.)
 * and provides a single source of truth for configuration values.
 */
object GuiConstants {
    /**
     * Oldest resource pack format the generated pack supports: Minecraft 1.21.4 is format 46.
     *
     * @see <a href="https://minecraft.wiki/w/Pack_format">Minecraft Wiki — Pack Format</a>
     */
    const val PACK_FORMAT = 46

    /**
     * Highest resource pack format checked against the wiki's table (Pack_format, "Resource pack format
     * history": 26.3 is 97.1, so major 97 covers every minor of it). Raise it after checking a newer
     * client; a pack that declares a range below the client's format is shown as incompatible.
     *
     * @see <a href="https://minecraft.wiki/w/Pack.mcmeta">Minecraft Wiki — pack.mcmeta</a>
     */
    const val PACK_MAX_FORMAT = 97

    /** Default HTTP port for the Ktor web editor server. */
    const val DEFAULT_HTTP_PORT = 8082

    /** Default Socket.IO port for real-time editor communication. */
    const val DEFAULT_SOCKET_PORT = 9093

    /** Maximum frame payload length (5 MB) for large asset transfers. */
    const val MAX_FRAME_PAYLOAD = 5 * 1024 * 1024
}
