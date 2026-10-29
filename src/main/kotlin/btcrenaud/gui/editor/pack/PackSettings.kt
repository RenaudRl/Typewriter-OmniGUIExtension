package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.resourcepack.PackPathGuard
import java.net.URI
import java.nio.file.Path

/**
 * What [GuiPackService] needs, read once from [GuiConfigEntry]: the folders resolved against the
 * Typewriter data folder, and the hosting and delivery choices checked.
 *
 * A value that cannot be honoured (a path outside the data folder, an address that is not an
 * http(s) URL) never stops the pack: the default replaces it and [warn] says so.
 */
data class PackSettings(
    val assetsDir: Path,
    val outputZip: Path,
    val pagesDir: Path,
    val description: String,
    val hostingEnabled: Boolean,
    val bindAddress: String,
    val port: Int,
    /** Where players download the pack (`<public address>/pack.zip`), or null when it is not to be sent. */
    val packUri: URI?,
    val sendOnJoin: Boolean,
    val prompt: String,
    val required: Boolean,
    /** Which pack ships the GUI: a pack plugin or OmniGUI itself. */
    val provider: PackProviderChoice = PackProviderChoice.AUTO,
    /** Whether OmniGUI asks the pack plugin to rebuild when the GUI content changed. */
    val rebuildAutomatically: Boolean = false,
) {
    companion object {
        /** Name of the hosted pack, in the URL players download it from. */
        const val PACK_PATH = "/pack.zip"

        /** [config] (null: the defaults) with its folders resolved against [dataFolder]. */
        fun from(config: GuiConfigEntry?, dataFolder: Path, warn: (String) -> Unit): PackSettings {
            val settings = config ?: GuiConfigEntry()
            val defaults = GuiConfigEntry()

            fun folder(setting: String, value: String, default: String): Path =
                PackPathGuard.resolveUnder(dataFolder, value) ?: run {
                    warn("[GUI] GuiConfigEntry.$setting '$value' is not a path inside the Typewriter data folder: using '$default'.")
                    PackPathGuard.resolveUnder(dataFolder, default) ?: error("default $setting '$default' is not inside the data folder")
                }

            return PackSettings(
                assetsDir = folder("packAssetsFolder", settings.packAssetsFolder, defaults.packAssetsFolder),
                outputZip = folder("packOutputFile", settings.packOutputFile, defaults.packOutputFile),
                pagesDir = dataFolder.resolve("pages"),
                description = settings.packDescription,
                hostingEnabled = settings.packHostingEnabled,
                bindAddress = settings.packHostingBindAddress,
                port = settings.packHostingPort,
                packUri = packUri(settings.packPublicUrl, warn),
                sendOnJoin = settings.packSendOnJoin,
                prompt = settings.packPrompt,
                required = settings.packRequired,
                provider = settings.packProvider,
                rebuildAutomatically = settings.packRebuildAutomatically,
            )
        }

        /** The pack URL under [publicUrl], or null when it is blank or not an http(s) address. */
        fun packUri(publicUrl: String, warn: (String) -> Unit): URI? {
            val trimmed = publicUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI("$trimmed$PACK_PATH") }.getOrNull()
            if (uri == null || uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrEmpty()) {
                // The value is not echoed: an address may carry credentials.
                warn("[GUI] GuiConfigEntry.packPublicUrl is not an http(s) address: the pack will not be sent to players.")
                return null
            }
            return uri
        }
    }
}
