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
    fun `exposure - a plain http public url to another machine is warned about, even on a loopback bind`() {
        write("editor:", "  enabled: true", "  public-url: http://editor.example.com")
        assertNotNull(load())
        assertTrue(warnings.single().contains("in clear"), warnings.toString())

        warnings.clear()
        write("editor:", "  enabled: true", "  public-url: http://localhost:8082/")
        assertNotNull(load())
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test
    fun `hosts - allowed hosts are host names only, public url host included`() {
        write(
            "editor:", "  enabled: true", "  public-url: https://Panel.Example.com:8443/",
            "  allowed-hosts: [edit.example.org, 'http://bad', 'bad:80']",
        )
        val settings = assertNotNull(load())
        assertEquals(setOf("localhost", "127.0.0.1", "[::1]", "panel.example.com", "edit.example.org"), settings.allowedHostNames)
        assertEquals("https://panel.example.com:8443", settings.publicBase.toString())
        assertEquals(2, warnings.size, warnings.toString())
    }

    @Test
    fun `public url - a path or a malformed value keeps the editor off`() {
        listOf("https://panel.example.com/editor", "https://panel.example.com/editor/", "https://panel.example.com//").forEach {
            write("editor:", "  enabled: true", "  public-url: '$it'")
            assertNull(load(), it)
            assertTrue(warnings.single().contains("has a path"), warnings.toString())
            warnings.clear()
        }
        listOf("ftp://x", "https://user:pw@panel.example.com", "https://panel.example.com/?a=1").forEach {
            write("editor:", "  enabled: true", "  public-url: '$it'")
            assertNull(load(), it)
            assertEquals(1, warnings.size, warnings.toString())
            assertFalse("pw" in warnings.single(), "credentials are never echoed")
            warnings.clear()
        }
    }

    @Test
    fun `cookie - __Host- prefixed exactly behind an https public url`() {
        write("editor:", "  enabled: true", "  public-url: https://panel.example.com")
        assertEquals("__Host-omnigui_session", assertNotNull(load()).sessionCookieName)
        write("editor:", "  enabled: true")
        assertEquals("omnigui_session", assertNotNull(load()).sessionCookieName)
    }

    @Test
    fun `hosts - an IPv6 bind is allowed in the compressed form a browser sends`() {
        write("editor:", "  enabled: true", "  bind: '2001:DB8:0:0:0:0:0:1'")
        val settings = assertNotNull(load())
        assertTrue("[2001:db8::1]" in settings.allowedHostNames, settings.allowedHostNames.toString())
        assertEquals("http://[2001:db8::1]:8082", settings.publicBase.toString())
    }

    @Test
    fun `hosts - IPv6 text follows RFC 5952`() {
        mapOf(
            "::1" to "::1",
            "::" to "::",
            "fe80:0:0:0:0:0:0:1" to "fe80::1",
            "2001:db8:0:1:1:1:1:1" to "2001:db8:0:1:1:1:1:1",
            "1:0:0:2:0:0:0:3" to "1:0:0:2::3",
            "1:0:0:2:2:0:0:3" to "1::2:2:0:0:3",
            "2001:0DB8:00AA:0:0:0:0:0" to "2001:db8:aa::",
        ).forEach { (input, expected) ->
            assertEquals(expected, EditorSettings.compressed(java.net.InetAddress.getByName(input) as java.net.Inet6Address), input)
        }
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
        write("editor:", "  enabled: true", "  bind: example.com", "  port: 70000", "  allowed-hosts: ['a b']")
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
            EditorHost(settings.copy(port = port, publicBase = java.net.URI("http://127.0.0.1:$port")), api = EditorFixture().api).use { host ->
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
