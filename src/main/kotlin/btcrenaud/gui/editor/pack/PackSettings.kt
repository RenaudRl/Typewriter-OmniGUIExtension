package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
import btcrenaud.gui.resourcepack.PackPathGuard
import com.typewritermc.engine.paper.entry.entries.Var
import java.net.URI
import java.nio.file.Path

/**
 * What [GuiPackService] needs, read once from [GuiConfigEntry]: the folders resolved against the
 * Typewriter data folder, and the hosting and delivery choices checked.
 *
 * A value that cannot be honoured (a path outside `gui/` in the data folder, an output that is not a
 * `.zip`, an address that is not a plain http(s) URL) never stops the pack: the default replaces it and
 * [warn] says so. The two paths are confined to `<data folder>/gui/` because the output file is
 * overwritten at every load: it must never be able to designate a page or the Typewriter configuration.
 */
data class PackSettings @JvmOverloads constructor(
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
    /** MiniMessage, resolved for each player it is shown to. */
    val prompt: Var<String>,
    val required: Boolean,
    val hostLimits: PackHostServer.Limits = PackHostServer.Limits(),
    /** Which pack ships the GUI: a pack plugin or OmniGUI itself. */
    val provider: PackProviderChoice = PackProviderChoice.AUTO,
    /** Whether OmniGUI asks the pack plugin to rebuild when the GUI content changed. */
    val rebuildAutomatically: Boolean = false,
) {
    companion object {
        /** Name of the hosted pack, in the URL players download it from. */
        const val PACK_PATH = "/pack.zip"

        /** Folder of the data folder that holds everything the pack feature reads and writes on its own. */
        private const val GUI_FOLDER = "gui"

        private const val ZIP_SUFFIX = ".zip"

        /** [config] (null: the defaults) with its folders resolved against [dataFolder]. */
        fun from(config: GuiConfigEntry?, dataFolder: Path, warn: (String) -> Unit): PackSettings {
            val settings = config ?: GuiConfigEntry()
            val defaults = GuiConfigEntry()
            val guiRoot = dataFolder.toAbsolutePath().normalize().resolve(GUI_FOLDER)

            fun confined(setting: String, value: String, default: String, expected: String, accept: (Path) -> Boolean): Path {
                val resolved = PackPathGuard.resolveUnder(dataFolder, value)
                    ?.takeIf { it != guiRoot && it.startsWith(guiRoot) && accept(it) }
                if (resolved != null) return resolved
                warn("[GUI] GuiConfigEntry.$setting '$value' is not $expected: using '$default'.")
                return PackPathGuard.resolveUnder(dataFolder, default) ?: error("default $setting '$default' is not inside the data folder")
            }

            var assets = confined(
                "packAssetsFolder", settings.packAssetsFolder, defaults.packAssetsFolder,
                "a folder inside '$GUI_FOLDER/' of the Typewriter data folder",
            ) { true }
            var output = confined(
                "packOutputFile", settings.packOutputFile, defaults.packOutputFile,
                "a $ZIP_SUFFIX file inside '$GUI_FOLDER/' of the Typewriter data folder",
            ) { it.fileName.toString().endsWith(ZIP_SUFFIX, ignoreCase = true) }

            // The output is rewritten, the assets are read: neither may sit inside the other.
            if (overlap(assets, output)) {
                warn("[GUI] GuiConfigEntry.packOutputFile and packAssetsFolder overlap: using the default output file.")
                output = PackPathGuard.resolveUnder(dataFolder, defaults.packOutputFile) ?: error("default output outside the data folder")
                if (overlap(assets, output)) {
                    warn("[GUI] GuiConfigEntry.packAssetsFolder contains the default output file: using the default assets folder.")
                    assets = PackPathGuard.resolveUnder(dataFolder, defaults.packAssetsFolder) ?: error("default assets outside the data folder")
                }
            }

            return PackSettings(
                assetsDir = assets,
                outputZip = output,
                pagesDir = dataFolder.resolve("pages"),
                description = settings.packDescription,
                hostingEnabled = settings.packHostingEnabled,
                bindAddress = settings.packHostingBindAddress,
                port = settings.packHostingPort.takeIf { it in 1..65535 } ?: run {
                    warn("[GUI] GuiConfigEntry.packHostingPort ${settings.packHostingPort} is not a TCP port (1 to 65535): using ${defaults.packHostingPort}.")
                    defaults.packHostingPort
                },
                packUri = packUri(settings.packPublicUrl, warn),
                sendOnJoin = settings.packSendOnJoin,
                prompt = settings.packPrompt,
                required = settings.packRequired,
                // The bounds of the editor fields, applied again: a hand-edited page can hold any number.
                hostLimits = PackHostServer.Limits(
                    maxConnections = settings.packHostingMaxConnections.coerceIn(1, 1024),
                    maxConnectionsPerIp = settings.packHostingMaxConnectionsPerIp.coerceIn(1, 1024),
                    exchangeTimeoutMillis = settings.packHostingExchangeTimeoutSeconds.coerceIn(5, 3600) * 1000L,
                ),
                provider = settings.packProvider,
                rebuildAutomatically = settings.packRebuildAutomatically,
            )
        }

        private fun overlap(assets: Path, output: Path): Boolean = output.startsWith(assets) || assets.startsWith(output)

        /**
         * The pack URL under [publicUrl], or null when it is blank or not a plain http(s) address: no
         * credentials, no query, no fragment (they would end up in logs, or be cut by the added path).
         * The result is assembled from its parts: the origin by the URI constructor, the path as it was
         * written (raw, so that a `%20` is neither decoded nor encoded twice).
         */
        fun packUri(publicUrl: String, warn: (String) -> Unit): URI? {
            val text = publicUrl.trim()
            if (text.isEmpty()) return null
            val parsed = runCatching { URI(text) }.getOrNull()
            val uri = parsed?.takeIf {
                it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrEmpty() &&
                    it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null
            }?.let {
                runCatching {
                    val origin = URI(it.scheme.lowercase(), null, it.host, it.port, null, null, null)
                    URI(origin.toString() + it.rawPath.orEmpty().trimEnd('/') + PACK_PATH)
                }.getOrNull()
            }
            if (uri == null) {
                // The value is not echoed: an address may carry credentials.
                warn("[GUI] GuiConfigEntry.packPublicUrl is not a plain http(s) address (no user:password, query or fragment): the pack will not be sent to players.")
            }
            return uri
        }
    }
}
