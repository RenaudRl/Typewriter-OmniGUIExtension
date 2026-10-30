package btcrenaud.gui.serializers

import btcrenaud.gui.GuiAudioData
import com.google.gson.JsonParser
import com.typewritermc.core.serialization.DataSerializer
import com.typewritermc.core.serialization.createDataSerializerGson
import com.typewritermc.engine.paper.entry.entries.ConstVar
import com.typewritermc.engine.paper.loader.dataSerializerModule
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertEquals

/** The menu sounds as the engine's entry Gson reads them: the object the editor writes, and the string of old entries. */
class GuiAudioDataLegacyFormTest {

    private val gson = createDataSerializerGson(koinApplication { modules(dataSerializerModule) }.koin.getAll<DataSerializer<*>>())

    private fun read(json: String): GuiAudioData = gson.fromJson(JsonParser.parseString(json), GuiAudioData::class.java)

    @Test
    fun `a sound stored as a plain string by an old entry is read as that sound`() {
        val audio = read("""{"onOpen": "minecraft:block.chest.open", "onClick": null}""")

        assertEquals("minecraft:block.chest.open", audio.onOpen?.soundId?.namespacedKey?.toString())
        assertEquals(null, audio.onClick)
    }

    @Test
    fun `a sound object written by the editor keeps its volume and pitch`() {
        val audio = read(
            """{"onScroll": {"soundId": {"type": "default", "value": "minecraft:item.book.page_turn"},
               "soundSource": {"type": "self"}, "track": "MASTER", "volume": 0.5, "pitch": 1.5}}""",
        )

        val sound = audio.onScroll ?: error("onScroll was not read")
        assertEquals("minecraft:item.book.page_turn", sound.soundId.namespacedKey.toString())
        assertEquals(0.5f, (sound.volume as ConstVar).value)
        assertEquals(1.5f, (sound.pitch as ConstVar).value)
    }
}
