package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.api.EntrySchemaRegistry
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a client's JSON may cost, and the two seams that keep Bukkit off the Ktor threads. */
class BoundedJsonTest {

    @Test
    fun `100000 opening brackets are refused as too deep, without building a tree`() {
        assertFailsWith<JsonTooDeepException> { BoundedJson.parse("[".repeat(100_000)) }
        assertFailsWith<JsonTooDeepException> { BoundedJson.parse("{\"a\":".repeat(100_000)) }
    }

    @Test
    fun `64 levels are read, the 65th is refused`() {
        assertTrue(BoundedJson.parse("[".repeat(64) + "]".repeat(64)).isJsonArray)
        assertFailsWith<JsonTooDeepException> { BoundedJson.parse("[".repeat(65) + "]".repeat(65)) }
    }

    @Test
    fun `depth is counted on the way down and back up, so wide documents are not depth`() {
        val wide = "[" + (1..5_000).joinToString(",") { "[[1]]" } + "]"
        assertEquals(5_000, BoundedJson.parse(wide).asJsonArray.size())
    }

    @Test
    fun `brackets inside a string do not count`() {
        val text = """{"s":"${"[".repeat(1_000)}"}"""
        assertEquals(1_000, BoundedJson.parseObject(text).get("s").asString.length)
    }

    @Test
    fun `text that is not one JSON value is a syntax error`() {
        listOf("", "{", "[1,", """{"a":1}{"b":2}""", "{}}", "nope", """{"a":}""").forEach {
            assertFailsWith<JsonSyntaxException>(it) { BoundedJson.parse(it) }
        }
    }

    @Test
    fun `the depth of a built tree is measured without recursion, as parse counts it`() {
        val deep = (1..10_000).fold(JsonParser.parseString("1")) { inner, _ -> JsonArray().apply { add(inner) } }
        assertEquals(10_000, BoundedJson.depthOf(deep))
        assertEquals(2, BoundedJson.depthOf(BoundedJson.parse("""{"a":[1],"b":2}""")))
        assertEquals(0, BoundedJson.depthOf(JsonParser.parseString("1")))
    }

    @Test
    fun `an array or a scalar is not an object`() {
        listOf("[]", "1", "\"x\"", "null").forEach { assertFailsWith<JsonSyntaxException>(it) { BoundedJson.parseObject(it) } }
    }
}

class EntrySchemaRegistryTest {

    private val extensions = JsonParser.parseString(
        """[{"entries":[
            {"id":"a","name":"A","extension":"X","contextKeys":[{"name":"k2"},{"name":"k1"}],"dataBlueprint":{"kind":"object"},"tags":["t"]},
            {"id":"b","contextKeys":[{"name":"k1"}]},
            {"name":"no id"}, 3]},
          {"entries":[{"id":"a","name":"duplicate"},{"id":"c"}]},
          "not an object",
          {"noEntries":true}]""",
    ).asJsonArray

    private val registry = EntrySchemaRegistry { extensions }

    @Test
    fun `every blueprint once, in the order of the extensions, junk skipped`() {
        val all = registry.all()
        assertEquals(listOf("a", "b", "c"), all.map { it.asJsonObject.get("id").asString })
        assertEquals("A", all[0].asJsonObject.get("name").asString)
        assertTrue(all[0].asJsonObject.has("dataBlueprint"))
        assertFalse(all[0].asJsonObject.has("contextKeys"), "only the blueprint travels")
    }

    @Test
    fun `context keys are deduplicated and sorted`() {
        assertEquals(listOf("k1", "k2"), registry.contextKeyNames())
    }

    @Test
    fun `a type is matched on its last segment, a blank type means every blueprint`() {
        assertEquals("b", registry.forType("ext:b").single().asJsonObject.get("id").asString)
        assertEquals(0, registry.forType("zzz").size())
        assertEquals(3, registry.forType("  ").size())
        assertEquals(3, registry.forType(null).size())
    }

    @Test
    fun `no extension loaded is an empty list`() {
        assertEquals(0, EntrySchemaRegistry { JsonArray() }.all().size())
    }

    @Test
    fun `menu types are what the extensions declare, by tag or by the layout contract of their blueprint`() {
        val declared = JsonParser.parseString(
            """[{"entries":[
                {"id":"tagged","tags":["gui_menu"]},
                {"id":"shop","dataBlueprint":{"kind":"object","fields":{
                  "layoutPool":{"kind":"list","type":{"kind":"algebraic","cases":{}}},"mainLayoutId":{"kind":"primitive"}}}},
                {"id":"pool_only","dataBlueprint":{"kind":"object","fields":{"layoutPool":{"kind":"list","type":{"kind":"algebraic"}}}}},
                {"id":"pool_as_text","dataBlueprint":{"kind":"object","fields":{
                  "layoutPool":{"kind":"primitive"},"mainLayoutId":{"kind":"primitive"}}}},
                {"id":"console_run_command","tags":["action"]}]}]""",
        ).asJsonArray
        assertEquals(setOf("open_gui", "tagged", "shop"), EntrySchemaRegistry { declared }.menuTypes())
    }

    @Test
    fun `an engine that cannot be read leaves open_gui alone`() {
        assertEquals(setOf("open_gui"), EntrySchemaRegistry { error("engine not up") }.menuTypes())
    }
}

class PackViewTest {

    /** A provider whose availability the test flips, counting how often it is asked. */
    private class Flipping(var available: Boolean) : btcrenaud.gui.resourcepack.ResourcePackProvider by FakeProvider() {
        val asked = AtomicInteger()
        override val providerId = "flip"
        override fun isAvailable(): Boolean = available.also { asked.incrementAndGet() }
    }

    private class CountingThread : GlobalThread {
        val hops = AtomicInteger()
        override suspend fun <T> run(block: () -> T): T = block().also { hops.incrementAndGet() }
    }

    @Test
    fun `availability is asked once on the global thread per window, and the view repeats that answer`() {
        var now = 0L
        val provider = Flipping(available = true)
        val registry = ResourcePackRegistry().apply { register(provider) }
        val thread = CountingThread()
        val view = PackView(registry, thread) { now }

        val first = runBlocking { view.view() }
        provider.available = false // flips after the question was asked: the view still says what it was told
        val second = runBlocking { view.view() }

        assertEquals(1, thread.hops.get(), "one hop for the whole window")
        assertEquals(1, provider.asked.get())
        assertTrue(first.getAllProviders().single().isAvailable())
        assertTrue(second.getAllProviders().single().isAvailable())
        assertEquals(1, first.getAllGlyphs().size, "the view serves what the provider holds")

        now += PackView.AVAILABILITY_TTL_MILLIS
        val third = runBlocking { view.view() }
        assertEquals(2, thread.hops.get())
        assertFalse(third.getAllProviders().single().isAvailable())
        assertEquals(0, third.getAllGlyphs().size, "an unavailable provider is not served")
    }

    @Test
    fun `reading the view never asks the real provider again`() {
        val provider = Flipping(available = true)
        val view = PackView(ResourcePackRegistry().apply { register(provider) }, GlobalThread.Inline)

        val resolved = runBlocking { view.view() }
        val before = provider.asked.get()
        repeat(5) { resolved.getAllGlyphs(); resolved.getAllAssets(); resolved.getAllProviders().forEach { it.isAvailable() } }

        assertEquals(before, provider.asked.get())
    }
}
