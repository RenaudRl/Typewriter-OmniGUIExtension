package btcrenaud.gui.demo

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.api.SlotRepetition
import btcrenaud.gui.editor.validation.MenuValidationService
import btcrenaud.gui.editor.web.FakeStaging
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.engine.paper.entry.StagingState
import kotlinx.coroutines.sync.Mutex
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class DemoPackTest {

    private fun entry(id: String, type: String, title: String = "T") = JsonObject().apply {
        addProperty("id", id)
        addProperty("name", id)
        addProperty("type", type)
        addProperty("title", title)
    }

    private fun menu(id: String, title: String = "T") = entry(id, "open_gui", title)

    private val pack = listOf(menu("omnigui_demo_index"), menu("omnigui_demo_a"))
    private val noError: (JsonObject, (String) -> JsonObject?) -> MenuValidationService.Result = { _, _ -> MenuValidationService.Result(emptyList()) }

    private fun installer(
        staging: FakeStaging,
        entries: List<JsonObject> = pack,
        validate: (JsonObject, (String) -> JsonObject?) -> MenuValidationService.Result = noError,
        retired: Set<String> = emptySet(),
        typeLoaded: (String) -> Boolean = { true },
    ) = DemoPackInstaller(staging = { staging }, entries = { entries }, validate = validate, retiredIds = retired, typeLoaded = typeLoaded)

    private fun shipped() = DemoPackResources.load()

    private fun shippedMenus() = shipped().filter { it.get("type")?.asString == "open_gui" }

    private fun ids(staging: FakeStaging) =
        staging.pages.getValue(DemoPackNames.PAGE_ID).getAsJsonArray("entries").map { it.asJsonObject.get("id").asString }

    @Test
    fun `first run creates the page and every menu`() {
        val staging = FakeStaging()
        val result = installer(staging).install()
        assertEquals(DemoPackResult.Installed(created = 2, updated = 0, unchanged = 0, removed = 0), result)
        assertEquals(listOf("omnigui_demo_index", "omnigui_demo_a"), ids(staging))
        assertEquals(DemoPackNames.PAGE_TYPE, staging.pages.getValue(DemoPackNames.PAGE_ID).get("type").asString)
    }

    @Test
    fun `a second run gives the same pages and writes nothing`() {
        val staging = FakeStaging()
        installer(staging).install()
        val before = staging.pages.mapValues { it.value.deepCopy() }
        staging.calls.clear()

        val result = installer(staging).install()

        assertEquals(DemoPackResult.Installed(created = 0, updated = 0, unchanged = 2, removed = 0), result)
        assertEquals(before, staging.pages.toMap())
        assertEquals(1, ids(staging).count { it == "omnigui_demo_index" })
        assertTrue(staging.calls.isEmpty(), "an identical entry must not touch the staging: ${staging.calls}")
    }

    @Test
    fun `an entry the admin edited is rewritten and the others are left`() {
        val staging = FakeStaging()
        installer(staging).install()
        staging.updateEntry(DemoPackNames.PAGE_ID, menu("omnigui_demo_a", title = "edited"))

        val result = installer(staging).install()

        assertEquals(DemoPackResult.Installed(created = 0, updated = 1, unchanged = 1, removed = 0), result)
        assertEquals("T", staging.entry(DemoPackNames.PAGE_ID, "omnigui_demo_a")!!.get("title").asString)
    }

    @Test
    fun `a retired demo entry is removed and a foreign entry of the page is kept`() {
        val staging = FakeStaging()
        staging.page(DemoPackNames.PAGE_ID, menu("omnigui_demo_old"), menu("my_own_menu"))

        val result = installer(staging, retired = setOf("omnigui_demo_old")).install()

        assertEquals(DemoPackResult.Installed(created = 2, updated = 0, unchanged = 0, removed = 1), result)
        assertEquals(setOf("my_own_menu", "omnigui_demo_index", "omnigui_demo_a"), ids(staging).toSet())
    }

    @Test
    fun `a user menu whose editor id starts with the demo prefix survives two runs`() {
        val staging = FakeStaging()
        staging.page(DemoPackNames.PAGE_ID, menu("omnigui_demo_boutique_3fa9c1"))
        val real = DemoPackInstaller(staging = { staging }, entries = { pack }, validate = noError, typeLoaded = { true })

        assertEquals(DemoPackResult.Installed(created = 2, updated = 0, unchanged = 0, removed = 0), real.install())
        assertEquals(DemoPackResult.Installed(created = 0, updated = 0, unchanged = 2, removed = 0), real.install())
        assertNotNull(staging.entry(DemoPackNames.PAGE_ID, "omnigui_demo_boutique_3fa9c1"))
    }

    @Test
    fun `no id is retired while the first demo ids are all kept`() {
        assertTrue(DemoPackNames.RETIRED_IDS.isEmpty())
    }

    @Test
    fun `a publication in progress is answered as busy before any write`() {
        val staging = FakeStaging().also { it.stagingState = StagingState.PUBLISHING }

        val result = installer(staging).install() as DemoPackResult.Refused

        assertEquals(DemoPackResult.Reason.BUSY, result.reason)
        assertTrue(staging.calls.isEmpty())
        assertNull(staging.pages[DemoPackNames.PAGE_ID])
    }

    @Test
    fun `a publication that starts during the writes is answered as busy, not as installed`() {
        val staging = FakeStaging()
        staging.afterCreate = { staging.stagingState = StagingState.PUBLISHING }

        val result = installer(staging).install() as DemoPackResult.Refused

        assertEquals(DemoPackResult.Reason.BUSY, result.reason)
    }

    @Test
    fun `a run marks the staging as written so the editor drops its page cache`() {
        val before = StagingLock.writeCount

        DemoPackRun(Mutex(), installer(FakeStaging()), { }, { }).run()

        assertTrue(StagingLock.writeCount > before)
    }

    @Test
    fun `an id used on another page refuses everything before any write`() {
        val staging = FakeStaging()
        staging.page("somewhere", menu("omnigui_demo_a"))

        val result = installer(staging).install() as DemoPackResult.Refused

        assertEquals(DemoPackResult.Reason.ID_TAKEN, result.reason)
        assertTrue("omnigui_demo_a (page somewhere)" in result.detail)
        assertNull(staging.pages[DemoPackNames.PAGE_ID])
        assertTrue(staging.calls.isEmpty())
    }

    @Test
    fun `a menu with a blocking error refuses everything before any write`() {
        val staging = FakeStaging()
        val failing: (JsonObject, (String) -> JsonObject?) -> MenuValidationService.Result = { menu, _ ->
            val broken = menu.get("id").asString == "omnigui_demo_a"
            MenuValidationService.Result(
                if (broken) listOf(MenuValidationService.Issue(MenuValidationService.Severity.ERROR, "x.broken", "broken", path = "p")) else emptyList(),
            )
        }

        val result = installer(staging, validate = failing).install() as DemoPackResult.Refused

        assertEquals(DemoPackResult.Reason.INVALID_MENU, result.reason)
        assertTrue("omnigui_demo_a: x.broken p" in result.detail)
        assertNull(staging.pages[DemoPackNames.PAGE_ID])
        assertTrue(staging.calls.isEmpty())
    }

    @Test
    fun `an entry of a type no extension declares is skipped and reported, the menus are still written`() {
        val staging = FakeStaging()
        val fact = entry("omnigui_demo_level", "permanent_fact")

        val result = installer(staging, entries = pack + fact, typeLoaded = { it != "permanent_fact" }).install()

        assertEquals(DemoPackResult.Installed(2, 0, 0, 0, skipped = listOf("omnigui_demo_level (permanent_fact)")), result)
        assertEquals(listOf("omnigui_demo_index", "omnigui_demo_a"), ids(staging))
    }

    @Test
    fun `an entry that is not a menu is written without the menu validation, and twice gives the same page`() {
        val staging = FakeStaging()
        val validated = mutableListOf<String>()
        val recording: (JsonObject, (String) -> JsonObject?) -> MenuValidationService.Result = { menu, lookup ->
            validated += menu.get("id").asString
            assertNotNull(lookup("omnigui_demo_chest"), "a menu sees the other entries of the pack")
            MenuValidationService.Result(emptyList())
        }
        val entries = pack + entry("omnigui_demo_chest", "gui_storage")

        assertEquals(DemoPackResult.Installed(3, 0, 0, 0), installer(staging, entries = entries, validate = recording).install())
        val before = staging.pages.mapValues { it.value.deepCopy() }
        assertEquals(DemoPackResult.Installed(0, 0, 3, 0), installer(staging, entries = entries, validate = recording).install())

        assertEquals(listOf("omnigui_demo_index", "omnigui_demo_a", "omnigui_demo_index", "omnigui_demo_a"), validated)
        assertEquals(before, staging.pages.toMap())
    }

    @Test
    fun `an entry that is not a menu whose id is used on another page refuses everything`() {
        val staging = FakeStaging()
        staging.page("somewhere", entry("omnigui_demo_chest", "gui_storage"))

        val result = installer(staging, entries = pack + entry("omnigui_demo_chest", "gui_storage")).install() as DemoPackResult.Refused

        assertEquals(DemoPackResult.Reason.ID_TAKEN, result.reason)
        assertNull(staging.pages[DemoPackNames.PAGE_ID])
    }

    @Test
    fun `a busy staging is answered, not waited for, and the textures are not touched`() {
        val staging = FakeStaging()
        val lock = Mutex(locked = true)
        var textures = 0
        val run = DemoPackRun(lock, installer(staging), { textures++ }, { })

        val result = run.run() as DemoPackResult.Refused

        assertEquals(DemoPackResult.Reason.BUSY, result.reason)
        assertEquals(0, textures)
        assertTrue(staging.calls.isEmpty())
    }

    @Test
    fun `the textures are written after a successful install only, and the lock is released`() {
        val lock = Mutex()
        var textures = 0
        val ok = DemoPackRun(lock, installer(FakeStaging()), { textures++ }, { })
        assertTrue(ok.run() is DemoPackResult.Installed)
        assertEquals(1, textures)
        assertFalse(lock.isLocked)

        val taken = FakeStaging().also { it.page("somewhere", menu("omnigui_demo_a")) }
        assertTrue(DemoPackRun(lock, installer(taken), { textures++ }, { }).run() is DemoPackResult.Refused)
        assertEquals(1, textures)
        assertFalse(lock.isLocked)
    }

    @Test
    fun `a texture failure is reported and does not undo the install`() {
        var failure: Exception? = null
        val run = DemoPackRun(Mutex(), installer(FakeStaging()), { throw java.io.IOException("disk full") }, { failure = it })

        assertTrue(run.run() is DemoPackResult.Installed)
        assertNotNull(failure)
    }

    @Test
    fun `the shipped menus follow the naming contract`() {
        val entries = shipped()
        val ids = entries.map { it.get("id").asString }
        assertEquals(48, shippedMenus().size)
        // The entries the menus name: the fact of the tiers, the storage and the leaderboard.
        assertEquals(
            mapOf("omnigui_demo_level" to "permanent_fact", "omnigui_demo_chest" to "gui_storage", "omnigui_demo_board" to "gui_leaderboard"),
            (entries - shippedMenus().toSet()).associate { it.get("id").asString to it.get("type").asString },
        )
        assertTrue(entries.all { DemoPackNames.isOwnName(it.get("id").asString) })
        // The four menus of the first demo keep their ids, so nothing has to be retired.
        assertTrue(ids.containsAll(listOf("omnigui_demo_index", "omnigui_demo_styles", "omnigui_demo_views", "omnigui_demo_hopper")))
    }

    @Test
    fun `the shipped menus pass the validation without a blocking error and install twice identically`() {
        EngineLoggerStub.install()
        val entries = shipped()
        val byId = entries.associateBy { it.get("id").asString }
        for (menu in shippedMenus()) {
            val issues = MenuValidationService.validate(menu, byId::get).issues
            val errors = issues.filter { it.severity == MenuValidationService.Severity.ERROR }
            assertTrue(errors.isEmpty(), "${menu.get("id").asString}: ${errors.map { "${it.code} ${it.path}" }}")
            // Every fact, storage and leaderboard a demo menu names is shipped with it.
            val dangling = issues.filter { it.code.startsWith("slot.fact.") || it.code.startsWith("storage.entry.") || it.code.startsWith("leaderboard.entry.") }
            assertTrue(dangling.isEmpty(), "${menu.get("id").asString}: ${dangling.map { "${it.code} ${it.path}" }}")
        }

        // The validator really runs here (not vacuous): a broken menu is caught.
        val broken = JsonParser.parseString("""{"id":"omnigui_demo_x","guiType":"NOPE"}""").asJsonObject
        assertTrue(MenuValidationService.validate(broken) { null }.errors.any { it.code == "menu.guiType.unknown" })

        val staging = FakeStaging()
        val real = DemoPackInstaller(staging = { staging }, typeLoaded = { true })
        assertEquals(DemoPackResult.Installed(entries.size, 0, 0, 0), real.install())
        val before = staging.pages.mapValues { it.value.deepCopy() }
        assertEquals(DemoPackResult.Installed(0, 0, entries.size, 0), real.install())
        assertEquals(before, staging.pages.toMap())
    }

    @Test
    fun `no shipped demo slot lets the player take its item`() {
        fun takes(element: com.google.gson.JsonElement): Boolean = when {
            element.isJsonObject -> element.asJsonObject.entrySet().any { (key, value) ->
                (key == "allowPickup" && value.isJsonPrimitive && value.asBoolean) || takes(value)
            }
            element.isJsonArray -> element.asJsonArray.any(::takes)
            else -> false
        }
        // Outside a storage a pickable decoration item is an unlimited supply.
        assertFalse(DemoPackResources.load().any(::takes))
    }

    @Test
    fun `no shipped demo layout puts two slots on the same cell`() {
        // SlotOverlay needs Bukkit items, so the cells are expanded from the JSON with the same SlotRepetition the render uses.
        fun JsonObject.int(key: String, default: Int) = get(key)?.takeIf { it.isJsonPrimitive }?.asInt ?: default
        val overlaps = mutableListOf<String>()
        // A slot with criteria is a tier: tiers share a cell on purpose, one shows at a time.
        fun JsonObject.isTier() = getAsJsonArray("criteria")?.isEmpty == false
        for (menu in shippedMenus()) {
            for (layout in menu.getAsJsonArray("layoutPool").map { it.asJsonObject }) {
                if (layout.get("case").asString != "simple") continue
                val value = layout.getAsJsonObject("value")
                val seen = HashSet<Pair<Int, Int>>()
                for (slot in value.getAsJsonArray("items").map { it.asJsonObject }.filterNot { it.isTier() }) {
                    val cells = SlotRepetition.expand(
                        slot.int("x", 0), slot.int("y", 0), slot.get("direction")?.asString,
                        slot.int("count", 1), slot.int("gap", 1), slot.int("repeatY", 1),
                    )
                    cells.filterNot(seen::add).forEach { (x, y) ->
                        overlaps += "${menu.get("id").asString}/${value.get("id").asString} at (x=$x, y=$y)"
                    }
                }
            }
        }
        assertEquals(emptyList(), overlaps)
    }

    @Test
    fun `the resource is valid json`() {
        assertTrue(JsonParser.parseString(javaClass.getResource(DemoPackNames.RESOURCE)!!.readText()).isJsonArray)
    }
}
