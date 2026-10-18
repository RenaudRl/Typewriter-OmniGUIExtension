package btcrenaud.gui.services

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.validation.MenuValidationService
import btcrenaud.gui.editor.validation.StateGraphValidator
import btcrenaud.gui.resourcepack.font.GuiTagResolvers
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.minimessage.MiniMessage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The frozen references of the web editor (the `game` folder of `gui-editor-web/src/fixtures`): menus as the
 * client received them during a zero-gap campaign. The generic ones (recette and demo menus) are
 * replayed here against the Kotlin side: the compiled title the editor writes must come out of
 * [TitleCompiler] as the very characters the client received, and the entry must pass the save-time
 * checks of the receipts it carries.
 *
 * When the ENGINE changes, the references are retaken by a new campaign, not touched up.
 */
class GameGoldensTest {

    init {
        EngineLoggerStub.install()
    }

    private val goldens: List<Pair<String, JsonObject>> =
        File(javaClass.getResource("/fixtures/game")!!.toURI()).listFiles { f -> f.extension == "json" }!!
            .sortedBy { it.name }
            .map { it.nameWithoutExtension to JsonParser.parseString(it.readText(Charsets.UTF_8)).asJsonObject }

    private fun plain(component: Component): String =
        ((component as? TextComponent)?.content() ?: "") + component.children().joinToString("") { plain(it) }

    private val parser = MiniMessage.builder()
        .editTags { it.resolver(GuiTagResolvers.shift()).resolver(GuiTagResolvers.line(null)) }
        .build()

    @Test
    fun `references cover the generic part of the measured fleet`() {
        assertTrue(goldens.size >= 40, "only ${goldens.size} references")
    }

    private fun titleOf(golden: JsonObject): String? =
        golden.getAsJsonObject("payload").getAsJsonObject("entry").get("title")?.takeIf { it.isJsonPrimitive }?.asString

    /**
     * A title that cannot be replayed offline: a placeholder is valued by the running server, and a
     * `gui_line` is measured with the alphabet of the pack that captured the reference (a custom
     * one, absent from the public extension, which ships the Vanilla alphabet only).
     */
    private val needsRuntime = Regex("<(gui_line|typewriter_[a-z_]+)")

    @Test
    fun `only the titles that need a running server or the capturing pack are left out`() {
        val left = goldens.filter { (_, g) -> titleOf(g)?.let(needsRuntime::containsMatchIn) == true }.map { it.first }
        assertEquals(
            listOf(
                "gui_recette_lignes", "gui_recette_placeholders", "gui_recette_rafraichi",
                "gui_recette_t1_opacite", "gui_recette_t6_texte", "gui_recette_t8_zordre",
            ),
            left,
        )
    }

    @Test
    fun `the compiled title yields the characters the client received`() {
        val mismatches = goldens.mapNotNull { (name, golden) ->
            val title = titleOf(golden)?.takeUnless(needsRuntime::containsMatchIn) ?: return@mapNotNull null
            val expected = golden.getAsJsonObject("game").get("title")
                ?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            val actual = plain(TitleCompiler.compileRaw(title) { parser.deserialize(it) })
            "$name: expected ${expected.map { "%04X".format(it.code) }}, got ${actual.map { "%04X".format(it.code) }}"
                .takeIf { actual != expected }
        }
        assertEquals(emptyList(), mismatches)
    }

    @Test
    fun `the receipts of every reference pass the save-time checks`() {
        val errors = goldens.flatMap { (name, golden) ->
            val entry = golden.getAsJsonObject("payload").getAsJsonObject("entry")
            val found = mutableListOf<MenuValidationService.Issue>()
            MenuValidationService.validateCompiledFonts(entry, found)
            MenuValidationService.validateCompiledViewports(entry, found)
            StateGraphValidator.validate(entry, found, 90)
            found.filter { it.severity == MenuValidationService.Severity.ERROR }.map { "$name: ${it.code} ${it.path}" }
        }
        assertEquals(emptyList(), errors)
    }
}
