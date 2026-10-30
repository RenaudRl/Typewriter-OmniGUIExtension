package btcrenaud.gui.api

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Guard: a menu text is parsed by [GuiText] only. Reading text through the engine's `asMini*` anywhere
 * else is how a PlaceholderAPI value (a LuckPerms prefix `<shift:-300>`) once became tags.
 * `TitleCompiler` is the one other caller: it parses the title of a menu with no viewer, so with no placeholder.
 */
class GuiTextEntryPointsTest {

    private val allowed = setOf("GuiText.kt", "TitleCompiler.kt")

    private fun sources(): List<File> =
        File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun `no source outside GuiText reads engine MiniMessage text`() {
        val offenders = sources().filter { it.name !in allowed }
            .filter { Regex("""\.asMini(WithResolvers|CE|Item)?\(""").containsMatchIn(it.readText()) }
            .map { it.name }

        assertEquals(emptyList(), offenders)
    }

    @Test
    fun `no source parses placeholders and then MiniMessage in one chain`() {
        val offenders = sources().filter {
            Regex("""parsePlaceholders\([^)]*\)\s*\.(asMini|let\s*\{\s*MiniMessage)""").containsMatchIn(it.readText())
        }.map { it.name }

        assertEquals(emptyList(), offenders)
    }
}
