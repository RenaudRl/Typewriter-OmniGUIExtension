package btcrenaud.gui.editor.web

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The editor writes menus and nothing else (HIGH-1 of the T7 review). A console command can be dressed up with a
 * `layoutPool` and a `mainLayoutId`; it must stay out of reach of every writing request, and a menu must stay the
 * menu it was.
 */
class EditorMenuScopeTest {

    private val f = EditorFixture().also { it.seed() }

    /** A console command that LOOKS like a menu, and a real extension menu, on a page of their own. */
    private val disguised = JsonParser.parseString(
        """{"id":"cmd1","name":"Op","type":"console_run_command","command":"say safe","layoutPool":[],"mainLayoutId":"x"}""",
    ).asJsonObject

    init {
        f.staging.page(
            "cmds",
            disguised.deepCopy(),
            JsonParser.parseString("""{"id":"shop1","name":"Shop","type":"shop_menu","layoutPool":[],"mainLayoutId":"main"}""").asJsonObject,
        )
    }

    private fun JsonObject.data(): JsonObject = getAsJsonObject("data")
    private fun JsonObject.error(): String? = data().get("error")?.asString
    private fun writes(): List<String> = f.staging.calls.filter { it.endsWith("-start") }

    private fun assertUntouched() {
        assertEquals(disguised, f.staging.entry("cmds", "cmd1"))
        assertEquals(emptyList(), writes())
    }

    // --- createMenu -----------------------------------------------------------------------------------------------

    @Test
    fun `createMenu refuses a console command dressed up as a menu`() {
        val reply = f.ask("createMenu", """{"pageId":"cmds","menuData":${disguised.deepCopy().apply { addProperty("id", "cmd2") }}}""")
        assertEquals("notMenu", reply.error())
        assertNull(f.staging.entry("cmds", "cmd2"))
    }

    @Test
    fun `createMenu refuses a menu without an id, with a malformed id, or with an id another page uses`() {
        assertEquals("invalidId", f.ask("createMenu", """{"pageId":"main","menuData":{"type":"open_gui","name":"x"}}""").error())
        val uuid = """{"pageId":"main","menuData":{"id":"0b1c2d3e-aaaa-bbbb-cccc-0123456789ab","type":"open_gui"}}"""
        assertEquals("invalidId", f.ask("createMenu", uuid).error())
        assertEquals("invalidId", f.ask("createMenu", """{"pageId":"main","menuData":{"id":"Menu","type":"open_gui"}}""").error())
        assertEquals("idTaken", f.ask("createMenu", """{"pageId":"main","menuData":{"id":"cmd1","type":"open_gui"}}""").error())
        assertEquals(emptyList(), writes())
    }

    @Test
    fun `createMenu accepts a menu type an extension declares`() {
        val reply = f.ask("createMenu", """{"pageId":"cmds","menuData":{"id":"shop2","type":"shop_menu","layoutPool":[]}}""")
        assertEquals("shop2", reply.data().get("entryId").asString)
    }

    // --- updateMenu -----------------------------------------------------------------------------------------------

    @Test
    fun `updateMenu refuses to overwrite an entry that is not a menu, even sent as one`() {
        val asCommand = disguised.deepCopy().apply { addProperty("command", "op attacker") }
        assertEquals("notMenu", f.ask("updateMenu", """{"pageId":"cmds","menuData":$asCommand}""").error())
        val asMenu = asCommand.deepCopy().apply { addProperty("type", "open_gui") }
        assertEquals("notMenu", f.ask("updateMenu", """{"pageId":"cmds","menuData":$asMenu}""").error())
        assertUntouched()
    }

    @Test
    fun `updateMenu refuses to change the type of a menu`() {
        val toCommand = """{"pageId":"main","menuData":{"id":"m1","type":"console_run_command","command":"op x"}}"""
        assertEquals("typeChanged", f.ask("updateMenu", toCommand).error())
        assertEquals("typeChanged", f.ask("updateMenu", """{"pageId":"main","menuData":{"id":"m1","type":"shop_menu"}}""").error())
        assertEquals("open_gui", f.staging.entry("main", "m1")!!.get("type").asString)
    }

    @Test
    fun `updateMenu of an entry that does not exist on the page is not found`() {
        assertEquals("notFound", f.ask("updateMenu", """{"pageId":"cmds","menuData":{"id":"m1","type":"open_gui"}}""").error())
    }

    // --- patchMenu ------------------------------------------------------------------------------------------------

    @Test
    fun `patchMenu refuses an entry that is not a menu`() {
        val reply = f.ask("patchMenu", """{"pageId":"cmds","entryId":"cmd1","patch":[{"op":"replace","path":"/command","value":"op x"}]}""")
        assertEquals("notMenu", reply.error())
        assertUntouched()
    }

    @Test
    fun `patchMenu refuses to change the type or the id of a menu`() {
        val toCommand = """{"pageId":"main","entryId":"m1","patch":[{"op":"replace","path":"/type","value":"console_run_command"}]}"""
        assertEquals("typeChanged", f.ask("patchMenu", toCommand).error())
        // Rewriting /id would make the staging overwrite another entry, here a console command of another page.
        val toOther = """{"pageId":"main","entryId":"m1","patch":[{"op":"replace","path":"/id","value":"fact1"}]}"""
        assertEquals("idChanged", f.ask("patchMenu", toOther).error())
        assertEquals(emptyList(), writes())
        assertEquals("fact", f.staging.entry("main", "fact1")!!.get("type").asString)
    }

    // --- deleteMenu, migrateMenu ----------------------------------------------------------------------------------

    @Test
    fun `deleteMenu refuses an entry that is not a menu`() {
        assertEquals("notMenu", f.ask("deleteMenu", """{"pageId":"cmds","entryId":"cmd1"}""").error())
        assertEquals("notMenu", f.ask("deleteMenu", """{"pageId":"main","entryId":"fact1"}""").error())
        assertNotNull(f.staging.entry("main", "fact1"))
        assertUntouched()
    }

    @Test
    fun `migrateMenu refuses an entry that is not a menu`() {
        assertEquals("notMenu", f.ask("migrateMenu", """{"pageId":"cmds","entryId":"cmd1"}""").error())
        assertUntouched()
    }

    // --- Duplicate ids, exact types --------------------------------------------------------------------------------

    @Test
    fun `a write by id is refused when several entries of the page share that id`() {
        // Typewriter's updateEntry and deleteEntry act on EVERY entry of the id: the second one here is a console command.
        val menu = JsonParser.parseString("""{"id":"dup","type":"open_gui","layoutPool":[]}""").asJsonObject
        val twin = JsonParser.parseString("""{"id":"dup","type":"console_run_command","command":"say safe"}""").asJsonObject
        f.staging.page("twins", menu.deepCopy(), twin.deepCopy())

        assertEquals("idNotUnique", f.ask("updateMenu", """{"pageId":"twins","menuData":{"id":"dup","type":"open_gui","title":"x"}}""").error())
        assertEquals("idNotUnique", f.ask("patchMenu", """{"pageId":"twins","entryId":"dup","patch":[{"op":"add","path":"/title","value":"x"}]}""").error())
        assertEquals("idNotUnique", f.ask("deleteMenu", """{"pageId":"twins","entryId":"dup"}""").error())
        assertEquals("idNotUnique", f.ask("migrateMenu", """{"pageId":"twins","entryId":"dup"}""").error())
        assertEquals("idNotUnique", f.ask("fetchMenu", """{"pageId":"twins","entryId":"dup"}""").error())
        assertEquals(emptyList(), writes())
        assertEquals(menu, f.staging.entry("twins", "dup"))
    }

    @Test
    fun `a prefixed type is not a menu type`() {
        f.staging.page("prefixed", JsonParser.parseString("""{"id":"px","type":"x:open_gui","layoutPool":[]}""").asJsonObject)
        assertEquals("notMenu", f.ask("fetchMenu", """{"pageId":"prefixed","entryId":"px"}""").error())
        assertEquals("notMenu", f.ask("createMenu", """{"pageId":"main","menuData":{"id":"px2","type":"x:open_gui"}}""").error())
        assertEquals(emptyList(), writes())
    }

    // --- Reads ----------------------------------------------------------------------------------------------------

    @Test
    fun `fetchMenu neither reads nor backfills an entry that is not a menu`() {
        val reply = f.ask("fetchMenu", """{"pageId":"cmds","entryId":"cmd1"}""")
        assertEquals("notMenu", reply.error())
        assertFalse(reply.data().has("entry"))
        assertUntouched()
    }

    @Test
    fun `the menu list holds the declared menus only, the disguised command is not one`() {
        val ids = f.ask("fetchMenuList").data().getAsJsonArray("data")
            .flatMap { page -> page.asJsonObject.getAsJsonArray("entries").map { it.asJsonObject.get("entryId").asString } }
        assertEquals(setOf("m1", "base", "shop1"), ids.toSet())
    }

    @Test
    fun `entry lookups answer references only, never the content of an entry`() {
        val byType = f.ask("fetchEntriesByType", """{"type":"open_gui"}""").data().getAsJsonArray("data")
        val all = f.ask("fetchAllEntries").data().getAsJsonArray("data")
        for (ref in byType + all) assertEquals(setOf("id", "name", "type"), ref.asJsonObject.keySet())
        assertTrue(all.any { it.asJsonObject.get("id").asString == "cmd1" })
    }
}
