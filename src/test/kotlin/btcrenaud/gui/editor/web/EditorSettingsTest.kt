package btcrenaud.gui.editor.web

import org.bukkit.configuration.file.YamlConfiguration
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.net.ServerSocket
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `gui_editor.yml`: defaults, token generation and refusal, exposure warnings, and the token kept out of every log. */
class EditorSettingsTest {

    private val folder: Path = createTempDirectory("omnigui-editor-settings")
    private val file: Path = folder.resolve(EditorNames.SETTINGS_FILE)
    private val warnings = mutableListOf<String>()

    private fun write(vararg lines: String) = file.writeText(lines.joinToString("\n"))

    private fun load(): EditorSettings? = EditorSettings.load(file, warnings::add)

    private fun yaml() = YamlConfiguration.loadConfiguration(file.toFile())

    @Test
    fun `exposure - a missing file is written with the editor off on 127_0_0_1`() {
        assertNull(load())
        assertTrue(file.exists())
        val yaml = yaml()
        assertEquals(false, yaml.getBoolean(EditorNames.KEY_ENABLED, true))
        assertEquals("127.0.0.1", yaml.getString(EditorNames.KEY_BIND))
        assertEquals(8082, yaml.getInt(EditorNames.KEY_PORT))
        assertEquals("", yaml.getString(EditorNames.KEY_AUTH_TOKEN))
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `exposure - a non-loopback bind without an https public url is warned about`() {
        write("editor:", "  enabled: true", "  bind: 0.0.0.0")
        assertNotNull(load())
        assertTrue(warnings.any { "without an https" in it }, warnings.toString())

        warnings.clear()
        write("editor:", "  enabled: true", "  bind: 0.0.0.0", "  public-url: https://editor.example.com")
        val settings = assertNotNull(load())
        assertTrue(warnings.isEmpty(), warnings.toString())
        assertTrue(settings.secureCookie)
        assertTrue("editor.example.com" in settings.allowedHostNames)
        assertFalse("0.0.0.0" in settings.allowedHostNames, "a wildcard bind is not a host name")
    }

    @Test
    fun `exposure - a bind given as a name falls back to loopback`() {
        write("editor:", "  enabled: true", "  bind: example.com", "  port: 70000")
        val settings = assertNotNull(load())
        assertEquals("127.0.0.1", settings.bind)
        assertEquals(EditorSettings.DEFAULT_PORT, settings.port)
        assertEquals(2, warnings.size, warnings.toString())
    }

    @Test
    fun `hosts - allowed hosts are host names only, public url host included`() {
        write(
            "editor:", "  enabled: true", "  public-url: https://Panel.Example.com:8443/editor/",
            "  allowed-hosts: [edit.example.org, 'http://bad', 'bad:80']",
        )
        val settings = assertNotNull(load())
        assertEquals(setOf("localhost", "127.0.0.1", "[::1]", "panel.example.com", "edit.example.org"), settings.allowedHostNames)
        assertEquals("https://panel.example.com:8443/editor", settings.publicBase.toString())
        assertEquals(2, warnings.size, warnings.toString())
    }

    @Test
    fun `token - an empty token is generated once, written to the file and reused`() {
        write("editor:", "  enabled: true", "  auth-token: ''")
        val first = assertNotNull(load())
        val written = assertNotNull(yaml().getString(EditorNames.KEY_AUTH_TOKEN))
        assertEquals(43, written.length, "256 bits in unpadded base64url")
        assertTrue(first.token.matches(written))
        assertTrue(assertNotNull(load()).token.matches(written))
    }

    @Test
    fun `token - disabled and short tokens keep the editor off`() {
        write("editor:", "  enabled: true", "  auth-token: disabled")
        assertNull(load())
        write("editor:", "  enabled: true", "  auth-token: short")
        assertNull(load())
        assertEquals(2, warnings.size, warnings.toString())
    }

    @Test
    fun `token - no log line, console output or toString carries the token`() {
        write("editor:", "  enabled: true", "  bind: example.com", "  public-url: 'ftp://x'", "  allowed-hosts: ['a b']")
        val captured = ByteArrayOutputStream()
        val (out, err) = System.out to System.err
        val settings: EditorSettings
        val tee = PrintStream(captured, true)
        System.setOut(tee)
        System.setErr(tee)
        try {
            settings = assertNotNull(load())
            val token = yaml().getString(EditorNames.KEY_AUTH_TOKEN)!!
            val port = ServerSocket(0).use { it.localPort }
            EditorHost(settings.copy(port = port, publicBase = java.net.URI("http://127.0.0.1:$port"))).use { host ->
                host.start()
                val http = RawHttp(port)
                assertEquals(401, http.post("/api/session", """{"token":"${token.dropLast(1)}x"}""").status)
                assertEquals(200, http.post("/api/session", """{"token":"$token"}""").status)
                assertEquals(400, http.post("/api/session", """{"token":"$token","code":"x"}""").status)
            }
            val logged = warnings + captured.toString() + settings.toString() + settings.token.toString()
            assertTrue(warnings.size >= 3, warnings.toString())
            logged.forEach { assertFalse(token in it, "token leaked in: $it") }
        } finally {
            System.setOut(out)
            System.setErr(err)
        }
    }
}
