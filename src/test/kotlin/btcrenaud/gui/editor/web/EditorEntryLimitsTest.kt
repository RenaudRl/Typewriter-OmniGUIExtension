package btcrenaud.gui.editor.web

import com.google.gson.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A message is at most 64 levels deep, but patches add up: the menu as it will be STORED is measured (MEDIUM-3 of the
 * T7 review). Past Typewriter's 255 levels, the page could not be read back at the next load.
 */
class EditorEntryLimitsTest {

    private val f = EditorFixture().also { it.seed() }

    private fun JsonObject.data(): JsonObject = getAsJsonObject("data")

    /** [levels] objects nested in one another, `{"a":{"a":…1…}}`. */
    private fun nested(levels: Int) = "{\"a\":".repeat(levels) + "1" + "}".repeat(levels)

    @Test
    fun `five patches of 60 more levels each, the second is refused and the stored menu stays within 64`() {
        val replies = (1..5).map { round ->
            val path = "/d" + "/a".repeat(60 * (round - 1))
            f.ask("patchMenu", """{"pageId":"main","entryId":"m1","patch":[{"op":"add","path":"$path","value":${nested(60)}}]}""").data()
        }

        assertTrue(replies[0].get("success").asBoolean, replies[0].toString())
        assertEquals("tooDeep", replies[1].get("error").asString)
        assertTrue(replies.drop(1).none { it.get("success").asBoolean })
        assertEquals(61, BoundedJson.depthOf(f.staging.entry("main", "m1")!!))
    }

    @Test
    fun `patches that add up past 1 MiB are refused before the write`() {
        val big = "x".repeat(600 * 1024)
        val first = f.ask("patchMenu", """{"pageId":"main","entryId":"m1","patch":[{"op":"add","path":"/big1","value":"$big"}]}""")
        val second = f.ask("patchMenu", """{"pageId":"main","entryId":"m1","patch":[{"op":"add","path":"/big2","value":"$big"}]}""")

        assertTrue(first.data().get("success").asBoolean)
        assertEquals("tooLarge", second.data().get("error").asString)
        assertFalse(f.staging.entry("main", "m1")!!.has("big2"))
    }

    // A created or replaced menu sits two levels inside its envelope, which BoundedJson already caps at 64: only its size
    // can exceed what is stored.
    @Test
    fun `createMenu and updateMenu measure the menu they write`() {
        val huge = "y".repeat(1024 * 1024)
        val largeCreate = """{"pageId":"main","menuData":{"id":"m9","type":"open_gui","title":"$huge"}}"""
        assertEquals("tooLarge", f.ask("createMenu", largeCreate).data().get("error").asString)
        val largeUpdate = """{"pageId":"main","menuData":{"id":"m1","type":"open_gui","title":"$huge"}}"""
        assertEquals("tooLarge", f.ask("updateMenu", largeUpdate).data().get("error").asString)
        assertEquals(emptyList(), f.staging.calls)
    }
}
