package btcrenaud.gui.editor.validation

import btcrenaud.gui.EngineLoggerStub
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** References of a menu to facts, storages and leaderboards, as the author is told about them at save time. */
class EntryReferenceValidatorTest {

    @BeforeTest
    fun logger() = EngineLoggerStub.install()

    private val staged = mapOf(
        "level" to entry("level", "permanent_fact"),
        "chest" to entry("chest", "gui_storage"),
        "board" to entry("board", "gui_leaderboard"),
    )

    private fun entry(id: String, type: String) = JsonObject().apply {
        addProperty("id", id)
        addProperty("type", type)
    }

    private fun menu(vararg layouts: String) = JsonParser.parseString(
        """{"id":"m","guiType":"CUSTOM","size":"54","mainLayoutId":"main","layoutPool":[${layouts.joinToString(",")}]}""",
    ).asJsonObject

    private fun simple(itemsJson: String) = """{"case":"simple","value":{"id":"main","items":[$itemsJson]}}"""

    private fun referenceIssues(menu: JsonObject): List<Pair<String, String>> =
        MenuValidationService.validate(menu, staged::get).issues
            .filter { it.code.endsWith(".unresolved") || it.code.endsWith(".wrongType") || it.code == "storage.entry.missing" }
            .onEach { assertEquals(MenuValidationService.Severity.WARNING, it.severity, it.code) }
            .map { it.code to it.path }

    @Test
    fun `a criteria and a modifier on a known fact report nothing`() {
        val items = """{"x":0,"y":0,"criteria":[{"fact":"level","operator":">=","value":5}],"modifiers":[{"fact":"level","operator":"+","value":1}]}"""
        assertEquals(emptyList(), referenceIssues(menu(simple(items))))
    }

    @Test
    fun `a criteria or a modifier on an unknown fact is a warning on that fact`() {
        val items = """{"x":0,"y":0,"criteria":[{"fact":"gone","operator":">=","value":5}],"modifiers":[{"fact":"","value":1},{"fact":"lost","value":1}]}"""
        assertEquals(
            listOf(
                "slot.fact.unresolved" to "layoutPool[0].items[0].criteria[0].fact",
                "slot.fact.unresolved" to "layoutPool[0].items[0].modifiers[1].fact",
            ),
            referenceIssues(menu(simple(items))),
        )
    }

    @Test
    fun `a storage without entry, with an unknown one or with a wrong one is a warning`() {
        fun storage(id: String, entryJson: String) = """{"case":"storage","value":{"id":"$id"$entryJson,"slots":[]}}"""
        val result = referenceIssues(
            menu(
                simple(""),
                storage("a", ""),
                storage("b", ""","entry":"nowhere""""),
                storage("c", ""","entry":"level""""),
                storage("d", ""","entry":"chest""""),
            ),
        )
        assertEquals(
            listOf(
                "storage.entry.missing" to "layoutPool[1].entry",
                "storage.entry.unresolved" to "layoutPool[2].entry",
                "storage.entry.wrongType" to "layoutPool[3].entry",
            ),
            result,
        )
    }

    @Test
    fun `a leaderboard on an unknown or a wrong entry is a warning, and its page buttons are checked`() {
        fun board(id: String, ref: String, buttonFact: String = "level") =
            """{"case":"leaderboard","value":{"id":"$id","leaderboard":"$ref","x":0,"y":1,"width":9,"height":1,""" +
                """"nextButton":{"x":8,"y":5,"criteria":[{"fact":"$buttonFact","operator":">","value":0}]}}}"""
        val result = referenceIssues(menu(simple(""), board("a", "nowhere"), board("b", "chest"), board("c", "board", "gone")))
        assertEquals(
            listOf(
                "leaderboard.entry.unresolved" to "layoutPool[1].leaderboard",
                "leaderboard.entry.wrongType" to "layoutPool[2].leaderboard",
                "slot.fact.unresolved" to "layoutPool[3].nextButton.criteria[0].fact",
            ),
            result,
        )
    }

    @Test
    fun `references never block a save`() {
        val items = """{"x":0,"y":0,"criteria":[{"fact":"gone","operator":">=","value":5}]}"""
        val result = MenuValidationService.validate(menu(simple(items), """{"case":"storage","value":{"id":"s","slots":[]}}""")) { null }
        assertTrue(result.isValid, "${result.errors}")
    }
}
