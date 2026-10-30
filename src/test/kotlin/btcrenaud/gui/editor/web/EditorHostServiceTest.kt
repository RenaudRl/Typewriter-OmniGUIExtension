package btcrenaud.gui.editor.web

import btcrenaud.gui.EngineLoggerStub
import org.bukkit.plugin.Plugin
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.UUID
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What `/tw omnigui editor` says when there is no link: off by choice, or enabled but failed (L7 bench). */
class EditorHostServiceTest {

    init {
        EngineLoggerStub.install()
    }

    private val folder = Files.createTempDirectory("omnigui-host")

    private val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
        if (method.name == "getDataFolder") folder.toFile() else error("unexpected call to Plugin.${method.name}")
    } as Plugin

    @AfterTest
    fun cleanUp() {
        EditorHostService.stop()
        folder.toFile().deleteRecursively()
    }

    @Test
    fun `an editor left off by the operator is DISABLED, not failed`() {
        EditorHostService.start(plugin, emptyMap())

        assertEquals(EditorHostService.State.DISABLED, EditorHostService.state)
        assertNull(EditorHostService.issueLink(UUID.randomUUID()))
    }

    @Test
    fun `an enabled editor whose settings are refused is FAILED`() {
        folder.resolve(EditorNames.SETTINGS_FILE).writeText("editor:\n  enabled: true\n  auth-token: disabled\n")

        EditorHostService.start(plugin, emptyMap())

        assertEquals(EditorHostService.State.FAILED, EditorHostService.state)
        assertNull(EditorHostService.issueLink(UUID.randomUUID()))
    }

    @Test
    fun `a settings file that cannot be read is FAILED`() {
        folder.resolve(EditorNames.SETTINGS_FILE).writeText("editor: [\n")

        EditorHostService.start(plugin, emptyMap())

        assertEquals(EditorHostService.State.FAILED, EditorHostService.state)
    }

    @Test
    fun `the command keeps a link the operator restyled without one`() {
        assertEquals("<b>Editor</b> <link><url></link>", withReachableLink("<b>Editor</b>"))
        assertEquals("go <link>here</link>", withReachableLink("go <link>here</link>"))
        assertEquals("go <url>", withReachableLink("go <url>"))
    }
}
