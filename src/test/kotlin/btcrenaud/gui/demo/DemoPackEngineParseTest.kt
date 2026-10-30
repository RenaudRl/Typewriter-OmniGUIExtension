package btcrenaud.gui.demo

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.core.serialization.DataSerializer
import com.typewritermc.core.serialization.createDataSerializerGson
import com.typewritermc.engine.paper.loader.dataSerializerModule
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every demo entry this extension declares goes through the engine's own entry parsing: the Gson the engine builds
 * from its serializer module (`createDataSerializerGson`), the class `extension.json` names for the entry type, and
 * `fromJson`, as `Library.parseEntry` does when it loads a page. A field the engine cannot read (a sound written as a
 * string, a wrong shape) fails here instead of as "Failed to parse entry" in the server log.
 */
class DemoPackEngineParseTest {

    private val gson: Gson = createDataSerializerGson(
        koinApplication { modules(dataSerializerModule) }.koin.getAll<DataSerializer<*>>(),
    )

    /**
     * Entry type to class name, as the KSP processor wrote it for the engine's extension loader. The test sources
     * have their own `extension.json`, so every copy on the classpath is read.
     */
    private val entryClasses: Map<String, String> =
        javaClass.classLoader.getResources("extension.json").toList().flatMap { url ->
            val extension = url.openStream().use { JsonParser.parseReader(it.reader(Charsets.UTF_8)).asJsonObject }
            extension.getAsJsonArray("entries").map { entry ->
                val obj = entry.asJsonObject
                obj.get("id").asString to obj.get("className").asString
            }
        }.toMap()

    private val entries: List<JsonObject> = DemoPackResources.load()

    @Test
    fun `every demo entry of an OmniGUI type is read by the engine's entry parser`() {
        val own = entries.filter { it.get("type").asString in entryClasses }
        val failures = own.mapNotNull { entry ->
            val id = entry.get("id").asString
            val clazz = Class.forName(entryClasses.getValue(entry.get("type").asString))
            runCatching { gson.fromJson(entry, clazz) }.exceptionOrNull()?.let { "$id: ${it.message}" }
        }

        assertTrue(failures.isEmpty(), "the engine would skip these demo entries:\n" + failures.joinToString("\n"))
        assertEquals(entries.count { it.get("type").asString == "open_gui" }, own.count { it.get("type").asString == "open_gui" })
    }

    @Test
    fun `the demo entries of another extension are only the ones the installer may skip`() {
        val foreign = entries.map { it.get("type").asString }.filterNot { it in entryClasses }.toSet()

        // The fact of the tier demo is a Basic extension entry; anything else would be skipped without a reason.
        if (foreign != setOf("permanent_fact")) fail("unexpected foreign entry types in the demo: $foreign")
    }
}
