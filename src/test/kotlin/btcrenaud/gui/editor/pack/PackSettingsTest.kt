package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
import com.typewritermc.engine.paper.entry.entries.ConstVar
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import java.net.URI
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackSettingsTest {

    private val data: Path = Path.of("server", "plugins", "Typewriter").toAbsolutePath().normalize()
    private val warnings = mutableListOf<String>()

    private fun settings(config: GuiConfigEntry?) = PackSettings.from(config, data, warnings::add)

    @Test
    fun `the defaults put the pack under the data folder and host nothing`() {
        val settings = settings(null)

        assertEquals(data.resolve("gui/assets"), settings.assetsDir)
        assertEquals(data.resolve("gui/packs/gui-pack.zip"), settings.outputZip)
        assertEquals(data.resolve("pages"), settings.pagesDir)
        assertEquals(false, settings.hostingEnabled)
        assertNull(settings.packUri)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `the configured folders are used`() {
        val settings = settings(GuiConfigEntry(packAssetsFolder = "gui/mine/assets", packOutputFile = "gui/mine/out/pack.ZIP"))

        assertEquals(data.resolve("gui/mine/assets"), settings.assetsDir)
        assertEquals(data.resolve("gui/mine/out/pack.ZIP"), settings.outputZip)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `a path inside the data folder but outside gui is refused, so a page or the configuration cannot be overwritten`() {
        for (outside in listOf("pages/menu.json", "pages/menu.zip", "config.yml", "config.zip", "plugins", "mine/assets", "guix/assets", "gui", "gui/", "gui/../pages/x.zip")) {
            warnings.clear()
            val settings = settings(GuiConfigEntry(packAssetsFolder = outside, packOutputFile = outside))

            assertEquals(data.resolve("gui/assets"), settings.assetsDir, outside)
            assertEquals(data.resolve("gui/packs/gui-pack.zip"), settings.outputZip, outside)
            assertEquals(2, warnings.size, "$outside: $warnings")
        }
    }

    @Test
    fun `the output must be a zip file`() {
        for (notZip in listOf("gui/packs/gui-pack", "gui/packs/gui-pack.json", "gui/packs/gui-pack.zip.tmp", "gui/packs/.zipx", "gui/packs/zip")) {
            warnings.clear()
            val settings = settings(GuiConfigEntry(packOutputFile = notZip))

            assertEquals(data.resolve("gui/packs/gui-pack.zip"), settings.outputZip, notZip)
            assertEquals(1, warnings.size, "$notZip: $warnings")
        }
    }

    @Test
    fun `an output inside the assets folder, or an assets folder holding the output, is refused`() {
        val inside = settings(GuiConfigEntry(packAssetsFolder = "gui/assets", packOutputFile = "gui/assets/generated/out.zip"))
        assertEquals(data.resolve("gui/assets"), inside.assetsDir)
        assertEquals(data.resolve("gui/packs/gui-pack.zip"), inside.outputZip)
        assertEquals(1, warnings.size, warnings.toString())

        warnings.clear()
        val holding = settings(GuiConfigEntry(packAssetsFolder = "gui/packs", packOutputFile = "gui/packs/mine/out.zip"))
        assertEquals(data.resolve("gui/assets"), holding.assetsDir, "the default output sits in gui/packs too: the assets folder falls back as well")
        assertEquals(data.resolve("gui/packs/gui-pack.zip"), holding.outputZip)
        assertEquals(2, warnings.size, warnings.toString())

        warnings.clear()
        val sameName = settings(GuiConfigEntry(packAssetsFolder = "gui/out.zip", packOutputFile = "gui/out.zip"))
        assertEquals(data.resolve("gui/packs/gui-pack.zip"), sameName.outputZip)
        assertEquals(1, warnings.size, warnings.toString())
    }

    @Test
    fun `the host limits come from the configuration, kept inside the editor bounds`() {
        assertEquals(PackHostServer.Limits(), settings(null).hostLimits, "the config defaults are the server defaults")

        val custom = settings(GuiConfigEntry(packHostingMaxConnections = 10, packHostingMaxConnectionsPerIp = 3, packHostingExchangeTimeoutSeconds = 30)).hostLimits
        assertEquals(PackHostServer.Limits(maxConnections = 10, maxConnectionsPerIp = 3, exchangeTimeoutMillis = 30_000), custom)

        val wild = settings(GuiConfigEntry(packHostingMaxConnections = Int.MAX_VALUE, packHostingMaxConnectionsPerIp = -4, packHostingExchangeTimeoutSeconds = 0)).hostLimits
        assertEquals(PackHostServer.Limits(maxConnections = 1024, maxConnectionsPerIp = 1, exchangeTimeoutMillis = 5_000), wild)
    }

    @Test
    fun `the prompt is a variable, empty by default`() {
        assertEquals(ConstVar(""), settings(null).prompt)
    }

    @Test
    fun `a path that leaves the data folder is replaced by the default, with a warning`() {
        for (escaping in listOf("../outside", "/etc", "C:/outside", "a/../../b", "..\\outside")) {
            warnings.clear()
            val settings = settings(GuiConfigEntry(packAssetsFolder = escaping, packOutputFile = escaping))

            assertEquals(data.resolve("gui/assets"), settings.assetsDir, escaping)
            assertEquals(data.resolve("gui/packs/gui-pack.zip"), settings.outputZip, escaping)
            assertEquals(2, warnings.size, "$escaping: $warnings")
        }
    }

    @Test
    fun `the public address becomes the URL of the pack`() {
        assertEquals(URI("http://play.example.com:8083/pack.zip"), settings(GuiConfigEntry(packPublicUrl = "http://play.example.com:8083")).packUri)
        assertEquals(URI("https://cdn.example.com/pack.zip"), settings(GuiConfigEntry(packPublicUrl = " https://cdn.example.com/ ")).packUri)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `the address is rebuilt from its parts, with the path prefix kept`() {
        assertEquals(URI("https://cdn.example.com/packs/gui/pack.zip"), settings(GuiConfigEntry(packPublicUrl = "HTTPS://cdn.example.com/packs/gui//")).packUri)
        assertEquals(URI("http://[::1]:8083/pack.zip"), settings(GuiConfigEntry(packPublicUrl = "http://[::1]:8083")).packUri)
        assertEquals(URI("http://127.0.0.1/pack.zip"), settings(GuiConfigEntry(packPublicUrl = "http://127.0.0.1")).packUri)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `a percent-encoded path prefix is kept as written, not decoded and encoded again`() {
        assertEquals("http://play.example.com/my%20packs/pack.zip", settings(GuiConfigEntry(packPublicUrl = "http://play.example.com/my%20packs/")).packUri.toString())
        assertEquals("http://play.example.com/a%2Fb/pack.zip", settings(GuiConfigEntry(packPublicUrl = "http://play.example.com/a%2Fb")).packUri.toString())
    }

    @Test
    fun `a port outside 1 to 65535 is replaced by the default, with a warning`() {
        for (bad in listOf(0, -1, 65536, 100_000)) {
            warnings.clear()
            assertEquals(8083, settings(GuiConfigEntry(packHostingPort = bad)).port, "$bad")
            assertEquals(1, warnings.size, "$bad: $warnings")
        }
        warnings.clear()
        assertEquals(65535, settings(GuiConfigEntry(packHostingPort = 65535)).port)
        assertEquals(1, settings(GuiConfigEntry(packHostingPort = 1)).port)
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `a placeholder in the prompt is inserted as text, never read as MiniMessage`() {
        val plain = PlainTextComponentSerializer.plainText()

        val prompt = PackDelivery.prompt("<green>Hello %player_name%") { "<red>Mallory</red>" }

        assertEquals("Hello <red>Mallory</red>", plain.serialize(prompt ?: Component.empty()))
        assertNull(PackDelivery.prompt("   ") { error("blank: nothing to resolve") })
        assertEquals("Hello %x%", plain.serialize(PackDelivery.prompt("Hello %x%") { it } ?: Component.empty()), "a token left unchanged stays")
    }

    @Test
    fun `an address with credentials, a query or a fragment is refused without echoing it`() {
        for (bad in listOf(
            "http://user:secret@play.example.com", "http://user@play.example.com:8083", "https://:token@host.example.com",
            "http://play.example.com/?token=abc", "http://play.example.com?x", "http://play.example.com/?",
            "http://play.example.com/#frag", "http://play.example.com#", "http://play.example.com/base?x=1#y",
        )) {
            warnings.clear()
            assertNull(settings(GuiConfigEntry(packPublicUrl = bad)).packUri, bad)
            assertEquals(1, warnings.size, bad)
            assertTrue(!warnings.single().contains("secret") && !warnings.single().contains("token") && !warnings.single().contains(bad), warnings.single())
        }
    }

    @Test
    fun `an address that is not http(s) is refused without echoing it`() {
        for (bad in listOf("ftp://example.com", "play.example.com:8083", "http://", "http://exa mple.com", "file:///etc/passwd")) {
            warnings.clear()
            assertNull(settings(GuiConfigEntry(packPublicUrl = bad)).packUri, bad)
            assertEquals(1, warnings.size, bad)
            assertTrue(!warnings.single().contains(bad), "the warning must not repeat the address: ${warnings.single()}")
        }
    }

    @Test
    fun `the delivery request keeps the fixed id, the hash, the prompt and the requirement`() {
        val uri = URI("http://play.example.com:8083/pack.zip")

        val request = PackDelivery.request(uri, "ab".repeat(20), "<green>Download", required = true)

        val pack = request.packs().single()
        assertEquals(PackDelivery.PACK_ID, pack.id())
        assertEquals(uri, pack.uri())
        assertEquals("ab".repeat(20), pack.hash())
        assertEquals("Download", PlainTextComponentSerializer.plainText().serialize(request.prompt() ?: Component.empty()))
        assertTrue(request.required())
    }

    @Test
    fun `a blank prompt means no message, and the pack is optional by default`() {
        val request = PackDelivery.request(URI("http://x.example/pack.zip"), "00".repeat(20), "  ", required = false)

        assertNull(request.prompt())
        assertEquals(false, request.required())
        assertNotEquals(java.util.UUID(0, 0), PackDelivery.PACK_ID)
    }
}
