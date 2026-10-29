package btcrenaud.gui.editor.web

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Two editor clients on the same entry. The patch carries, field by field, the value the client believed it found
 * (`test`); if another client changed it, nothing is written and the fields in conflict are named: the client resyncs
 * instead of overwriting.
 */
class JsonPatchTest {

    private fun obj(json: String): JsonObject = JsonParser.parseString(json).asJsonObject
    private fun ops(json: String): JsonArray = JsonParser.parseString(json).asJsonArray

    @Test
    fun `a satisfied test lets the patch through`() {
        val result = JsonPatch.apply(
            obj("""{"title":"a","size":27}"""),
            ops("""[{"op":"test","path":"/title","value":"a"},{"op":"replace","path":"/title","value":"b"}]"""),
        )
        assertEquals(obj("""{"title":"b","size":27}"""), result)
    }

    @Test
    fun `a test on a value changed elsewhere refuses the whole patch and names every field`() {
        val error = assertFailsWith<JsonPatch.ConflictException> {
            JsonPatch.apply(
                obj("""{"title":"changed elsewhere","layoutPool":[{"case":"simple"}],"size":27}"""),
                ops(
                    """[{"op":"test","path":"/title","value":"a"},
                        {"op":"test","path":"/layoutPool","value":[]},
                        {"op":"test","path":"/size","value":27},
                        {"op":"replace","path":"/title","value":"b"}]""",
                ),
            )
        }
        assertEquals(listOf("/title", "/layoutPool"), error.paths)
    }

    @Test
    fun `a test without a value requires the field to be absent`() {
        JsonPatch.apply(obj("{}"), ops("""[{"op":"test","path":"/_gui_states"},{"op":"add","path":"/_gui_states","value":{}}]"""))
        val error = assertFailsWith<JsonPatch.ConflictException> {
            JsonPatch.apply(obj("""{"_gui_states":{"x":1}}"""), ops("""[{"op":"test","path":"/_gui_states"}]"""))
        }
        assertEquals(listOf("/_gui_states"), error.paths)
    }

    @Test
    fun `equality is structural, not textual`() {
        JsonPatch.apply(obj("""{"s":{"b":1.0,"a":[1,2]}}"""), ops("""[{"op":"test","path":"/s","value":{"a":[1,2],"b":1}}]"""))
    }

    @Test
    fun `add inserts into an array, replace on a missing key adds, remove of a missing key is a no-op`() {
        val result = JsonPatch.apply(
            obj("""{"a":[1,3]}"""),
            ops("""[{"op":"add","path":"/a/1","value":2},{"op":"replace","path":"/b","value":true},{"op":"remove","path":"/missing"}]"""),
        )
        assertEquals(obj("""{"a":[1,2,3],"b":true}"""), result)
    }
}
