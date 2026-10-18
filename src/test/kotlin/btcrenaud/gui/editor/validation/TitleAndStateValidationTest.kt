package btcrenaud.gui.editor.validation

import btcrenaud.gui.editor.validation.MenuValidationService.Issue
import btcrenaud.gui.editor.validation.MenuValidationService.Severity
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.kyori.adventure.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals

/** Receipts and tags of the title compiler, and the state graph, as the author is told about them at save time. */
class TitleAndStateValidationTest {

    // ─── <gui_line> ─────────────────────────────────────────────────────────

    private fun lineIssues(titleJson: String, available: ((Key) -> Boolean)?): List<Pair<String, String>> {
        val entry = JsonParser.parseString("""{"title":$titleJson}""").asJsonObject
        val found = mutableListOf<Issue>()
        MenuValidationService.validateTitleLines(entry, found, available)
        return found.map { it.code to it.path }
    }

    private val line = """"<gui_line:5:left:90:uicore:text/d0>Name</gui_line>""""

    @Test
    fun `an unknown alphabet is a warning on the title`() {
        assertEquals(listOf("title.line.alphabetUnavailable" to "title"), lineIssues(line) { false })
    }

    @Test
    fun `a known alphabet reports nothing`() {
        assertEquals(emptyList(), lineIssues(line) { true })
    }

    @Test
    fun `without an alphabet lookup the check is skipped`() {
        assertEquals(emptyList(), lineIssues(line, null))
    }

    @Test
    fun `unreadable arguments are reported even without a lookup`() {
        assertEquals(
            listOf("title.line.invalid" to "title"),
            lineIssues(""""<gui_line:high:left:90:uicore:text/d0>Name</gui_line>"""", null),
        )
    }

    @Test
    fun `each missing alphabet is reported once per tag`() {
        val seen = mutableListOf<Key>()
        lineIssues(""""<gui_line:5:left:90:a:one>x</gui_line><gui_line:6:left:90:b:two>y</gui_line>"""") { seen += it; false }
        assertEquals(listOf(Key.key("a", "one"), Key.key("b", "two")), seen)
    }

    // ─── Compiled font providers ────────────────────────────────────────────

    private fun withCompiled(vararg providers: JsonObject) = JsonObject().apply {
        add("_compiled_font_providers", JsonArray().apply { providers.forEach(::add) })
    }

    private fun provider(file: String, ascent: Int = 7, height: Int = 18) = JsonObject().apply {
        addProperty("file", file)
        addProperty("char", "\\uE000")
        addProperty("ascent", ascent)
        addProperty("height", height)
    }

    private fun fontIssues(entry: JsonObject) =
        mutableListOf<Issue>().also { MenuValidationService.validateCompiledFonts(entry, it) }

    @Test
    fun `a title glyph with a valid identifier is accepted`() {
        assertEquals(emptyList(), fontIssues(withCompiled(provider("minecraft:gui/ninepatch/abc.png"))).map { it.code })
    }

    @Test
    fun `a Windows disk path is refused at save time`() {
        val issues = fontIssues(withCompiled(provider("minecraft:gui/ok.png"), provider("plugins\\Typewriter\\gui\\a.png")))
        assertEquals(listOf("title.compiledFont.invalid"), issues.map { it.code })
        assertEquals("_compiled_font_providers[1]", issues.single().path)
        assertEquals(Severity.ERROR, issues.single().severity)
    }

    @Test
    fun `an ascent above the height is refused at save time`() {
        assertEquals(
            listOf("title.compiledFont.invalid"),
            fontIssues(withCompiled(provider("minecraft:gui/ok.png", ascent = 20, height = 18))).map { it.code },
        )
    }

    // ─── Compiled viewports ─────────────────────────────────────────────────

    private fun viewportIssues(entry: JsonObject) =
        mutableListOf<Issue>().also { MenuValidationService.validateCompiledViewports(entry, it) }

    @Test
    fun `a refused compiled viewport blocks saving, a valid one passes`() {
        val valid = JsonObject().apply {
            addProperty("key", "0a1b2c3d"); addProperty("name", "map")
            addProperty("width", 4); addProperty("height", 4); addProperty("ascent", 2)
            add("items", JsonArray())
        }
        val tooTall = valid.deepCopy().apply { addProperty("ascent", 9) }
        val entry = JsonObject().apply { add("_compiled_viewports", JsonArray().apply { add(valid); add(tooTall) }) }
        val issues = viewportIssues(entry)
        assertEquals(listOf("title.viewport.invalid"), issues.map { it.code })
        assertEquals("_compiled_viewports[1]", issues.single().path)
        assertEquals(Severity.ERROR, issues.single().severity)
    }

    @Test
    fun `a viewport tag without a compiled specification is reported`() {
        val issues = viewportIssues(JsonObject().apply { addProperty("title", "<gui_viewport:0a1b2c3d>") })
        assertEquals(listOf("title.viewport.missing"), issues.map { it.code })
        assertEquals("title", issues.single().path)
    }

    // ─── State graph ────────────────────────────────────────────────────────

    private fun state(id: String, build: JsonObject.() -> Unit = {}) = id to JsonObject().apply {
        addProperty("id", id); addProperty("name", id); build()
    }

    private fun stateIssues(vararg states: Pair<String, JsonObject>, addressableSize: Int = 54): List<Issue> {
        val entry = JsonObject().apply {
            add("_gui_states", JsonObject().apply { states.forEach { (id, state) -> add(id, state) } })
        }
        return mutableListOf<Issue>().also { StateGraphValidator.validate(entry, it, addressableSize) }
    }

    private fun conditions(vararg raw: String) = JsonArray().apply { raw.forEach { add(JsonParser.parseString(it)) } }

    @Test
    fun `a well formed state graph reports nothing`() {
        val issues = stateIssues(
            state("base"),
            state("vip") {
                addProperty("parentId", "base")
                add("conditions", conditions("""{"type":"fact","factKey":"x","operator":"GTE","value":1}""", """{"type":"always"}"""))
            },
        )
        assertEquals(emptyList(), issues.map { it.code })
    }

    @Test
    fun `an id that differs from its key is an error`() {
        val bad = "key" to JsonObject().apply { addProperty("id", "other"); addProperty("name", "n") }
        assertEquals(listOf("state.id.invalid"), stateIssues(bad).map { it.code })
    }

    @Test
    fun `a missing parent and a parent cycle are errors`() {
        assertEquals(listOf("state.parent.missing"), stateIssues(state("a") { addProperty("parentId", "ghost") }).map { it.code })
        val cycle = stateIssues(state("a") { addProperty("parentId", "b") }, state("b") { addProperty("parentId", "a") })
        assertEquals(listOf("state.parent.cycle", "state.parent.cycle"), cycle.map { it.code })
    }

    @Test
    fun `unknown condition types, operators and missing children are errors`() {
        val issues = stateIssues(
            state("a") {
                add("conditions", conditions(
                    """{"type":"bogus"}""",
                    """{"type":"fact","factKey":"x","operator":"~~"}""",
                    """{"type":"and"}""",
                    """{"type":"not"}""",
                ))
            },
        )
        assertEquals(
            listOf(
                "state.condition.type.unknown", "state.condition.operator.unknown",
                "state.condition.children.missing", "state.condition.inner.missing",
            ),
            issues.map { it.code },
        )
    }

    @Test
    fun `layout overrides must stay inside the inventory and not contradict themselves`() {
        val issues = stateIssues(
            state("a") {
                add("layoutOverrides", JsonParser.parseString("""{"visibleSlots":[1,60],"hiddenSlots":[1],"activePage":-1}"""))
            },
        )
        assertEquals(
            listOf("state.layout.visibility.conflict", "state.layout.slot.outOfBounds", "state.layout.page.invalid"),
            issues.map { it.code },
        )
    }

    @Test
    fun `a layer override key the engine ignores is a warning, a slot key is not`() {
        val issues = stateIssues(
            state("a") {
                add("layerOverrides", JsonParser.parseString("""{"background":{"visible":false},"3:2":{"visible":false},"17":{"visible":false}}"""))
            },
        )
        assertEquals(listOf("state.override.key.noEffect"), issues.map { it.code })
        assertEquals(Severity.WARNING, issues.single().severity)
        assertEquals("_gui_states.a/layerOverrides.background", issues.single().path)
    }

    @Test
    fun `override values are bounded`() {
        val issues = stateIssues(
            state("a") {
                add("layerOverrides", JsonParser.parseString(
                    """{"1":{"opacity":2,"amount":0,"customModelData":-1,"material":"NOT_A_MATERIAL_AT_ALL"}}""",
                ))
            },
        )
        assertEquals(
            listOf("state.override.opacity.invalid", "state.override.amount.invalid", "state.override.model.invalid", "state.override.material.invalid"),
            issues.map { it.code },
        )
    }
}
