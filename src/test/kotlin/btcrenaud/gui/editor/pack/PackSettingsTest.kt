package btcrenaud.gui.editor.pack

import btcrenaud.gui.GuiConfigEntry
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
        val settings = settings(GuiConfigEntry(packAssetsFolder = "mine/assets", packOutputFile = "mine/out/pack.zip"))

        assertEquals(data.resolve("mine/assets"), settings.assetsDir)
        assertEquals(data.resolve("mine/out/pack.zip"), settings.outputZip)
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
