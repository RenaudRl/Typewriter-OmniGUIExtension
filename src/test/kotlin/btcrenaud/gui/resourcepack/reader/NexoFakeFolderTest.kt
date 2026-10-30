package btcrenaud.gui.resourcepack.reader

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.PngHeader
import btcrenaud.gui.editor.pack.PackFingerprint
import btcrenaud.gui.editor.pack.carrier.NexoCarrier
import btcrenaud.gui.editor.web.VanillaOverrides
import btcrenaud.gui.resourcepack.adapters.readNexoTexture
import com.google.gson.JsonParser
import com.nexomc.nexo.NexoPlugin
import com.nexomc.nexo.glyphs.Glyph
import kotlinx.coroutines.runBlocking
import net.kyori.adventure.key.Key
import team.unnamed.creative.model.ModelTexture
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Stand-ins for Nexo's classes under names of their own; the names of the methods are the ones javap shows in nexo-1.29.1.jar.

/** `ItemBuilder.getItemModel()` and `getNexoMeta()`. */
class NexoFakeBuilder(private val model: Key?, private val meta: NexoFakeMeta) {
    fun getItemModel(): Key? = model

    fun getNexoMeta(): NexoFakeMeta = meta
}

/** `NexoMeta.getModel()`, `getTextureLayers()` and `getTextureVariables()`. */
class NexoFakeMeta(
    private val model: Key? = null,
    private val layers: List<ModelTexture> = emptyList(),
    private val variables: Map<String, ModelTexture> = emptyMap(),
) {
    fun getModel(): Key? = model

    fun getTextureLayers(): List<ModelTexture> = layers

    fun getTextureVariables(): Map<String, ModelTexture> = variables
}

class NexoFakeTexture(private val key: Key?) : ModelTexture {
    override fun key(): Key? = key
}

/** `NexoItems.itemFromId(String)`: the items of the fake Nexo, by id. */
object NexoFakeItems {
    val items = mutableMapOf<String, NexoFakeBuilder>()

    @JvmStatic
    fun itemFromId(id: String): NexoFakeBuilder? = items[id]
}

/** A Nexo whose `ItemBuilder` has `getItemModel()` and nothing else (an older version): the reader must still work. */
class NexoFakeBareBuilder {
    fun getItemModel(): Key? = null
}

object NexoFakeBareItems {
    @JvmStatic
    fun itemFromId(id: String): NexoFakeBareBuilder? = if (id == "ruby") NexoFakeBareBuilder() else null
}
/** `NexoPrePackGenerateEvent.addResourcePack(File)`. */
class NexoFakeEvent(private val answer: Boolean, private val failure: Exception? = null) {
    var received: File? = null

    fun addResourcePack(file: File): Boolean {
        received = file
        failure?.let { throw it }
        return answer
    }
}

/** A glyph whose reading fails, as an animated one might. */
class NexoBrokenGlyph : Glyph("broken", Key.key("minecraft", "x.png"), 8, emptyList()) {
    override fun getUnicodes(): List<String> = throw IllegalStateException("animated glyph is not ready")
}

/**
 * Nexo as the readers meet it, against a fake `plugins/Nexo` folder written in a temporary directory (PNGs generated here):
 * the item textures, the vanilla menu overrides, the glyph bitmaps, the pack carrier. What the real jar does is not run.
 */
class NexoFakeFolderTest {

    private val root: Path = createTempDirectory("omnigui-nexo")
    private val nexo: Path = Files.createDirectories(root.resolve("plugins/Nexo"))
    private val loader: ClassLoader = javaClass.classLoader
    private val generic54 = "assets/minecraft/textures/gui/container/generic_54.png"

    @BeforeTest
    fun stubEngine() = EngineLoggerStub.install()

    @AfterTest
    fun cleanUp() {
        NexoFakeItems.items.clear()
        NexoPlugin.glyphs = emptyList()
        root.toFile().deleteRecursively()
    }

    private fun id(raw: String) = assertNotNull(PackItemId.parse(raw), raw)

    private fun reader(dataFolder: Path = nexo) = assertNotNull(
        NexoPackReader.create(loader, dataFolder, NexoFakeItems::class.java.name, NexoFakeBuilder::class.java.name),
    )

    private fun icon(reader: NexoPackReader, id: String): ByteArray? =
        reader.files().use { PackIconResolver.icon(it, id(id), assertNotNull(reader.describe(id(id)), "$id is not known to Nexo")) }

    private fun item(id: String, meta: NexoFakeMeta = NexoFakeMeta(), model: Key? = null) {
        NexoFakeItems.items[id] = NexoFakeBuilder(model, meta)
    }

    /** A PNG with a valid signature and `IHDR` that no decoder can read: what a protected archive can hand out. */
    private val undecodable = PackTestFixtures.pngAnnouncing(16, 16)

    // --- item textures ---------------------------------------------------------------------------------------------

    @Test
    fun `an item texture is found through the zip Nexo built, models and textures carrying random names (SIMPLE obfuscation)`() {
        val ruby = PackTestFixtures.png(0xAA0000)
        PackTestFixtures.writeZip(nexo.resolve("pack/pack.zip"), mapOf(
            "assets/nexo/items/ruby.json" to """{"model":{"type":"minecraft:model","model":"nexo:0f1e2d3c-aaaa-bbbb"}}""".toByteArray(),
            "assets/nexo/models/0f1e2d3c-aaaa-bbbb.json" to """{"parent":"minecraft:item/generated","textures":{"layer0":"nexo:9a8b7c6d-cccc-dddd"}}""".toByteArray(),
            "assets/nexo/textures/9a8b7c6d-cccc-dddd.png" to ruby,
        ))
        item("ruby")

        assertContentEquals(ruby, icon(reader(), "nexo:ruby"))
    }

    @Test
    fun `an item texture is found in the source folder by the texture the item declares, when the zip names nothing readable (FULL obfuscation)`() {
        val axe = PackTestFixtures.png(0x00AA00)
        PackTestFixtures.writeZip(nexo.resolve("pack/pack.zip"), mapOf(
            "assets/zz9k/items/forest_axe.json" to """{"model":{"type":"minecraft:model","model":"zz9k:1234"}}""".toByteArray(),
            "assets/zz9k/textures/5678.png" to axe,
        ))
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf("assets/nexo/textures/item/nexo_defaults/forest_axe.png" to axe))
        // `Pack.texture: nexo:item/nexo_defaults/forest_axe`, an id that does not name the texture
        item("axe", NexoFakeMeta(layers = listOf(NexoFakeTexture(Key.key("nexo", "item/nexo_defaults/forest_axe")))))
        item("tools", NexoFakeMeta(variables = mapOf("top" to NexoFakeTexture(null), "bottom" to NexoFakeTexture(Key.key("nexo:item/nexo_defaults/forest_axe")))))

        assertContentEquals(axe, icon(reader(), "nexo:axe"))
        assertContentEquals(axe, icon(reader(), "nexo:tools"), "a reference (no key) is skipped, the next texture answers")
    }

    @Test
    fun `the model of NexoMeta is the hint when the item sets no item model, and the item model comes first`() {
        item("plain", NexoFakeMeta(model = Key.key("nexo", "custom/plain_model")))
        item("named", NexoFakeMeta(model = Key.key("nexo", "ignored")), model = Key.key("nexo", "named_model"))
        val reader = reader()

        assertEquals("nexo:custom/plain_model", reader.describe(id("nexo:plain"))?.model)
        assertEquals("nexo:named_model", reader.describe(id("nexo:named"))?.model)
    }

    @Test
    fun `an item texture that does not decode is refused and the next source answers`() {
        val loose = PackTestFixtures.png(0x0000AA)
        PackTestFixtures.writeZip(nexo.resolve("pack/pack.zip"), mapOf("assets/nexo/textures/item/ruby.png" to undecodable))
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf("assets/nexo/textures/item/ruby.png" to loose))
        item("ruby")

        assertContentEquals(loose, icon(reader(), "nexo:ruby"), "the zip entry has a good header and cannot be decoded")
    }

    @Test
    fun `an item whose only texture does not decode has no icon`() {
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf("assets/nexo/textures/item/ruby.png" to undecodable))
        item("ruby")

        assertNull(icon(reader(), "nexo:ruby"))
    }

    @Test
    fun `without a Nexo folder there is nothing to read and nothing thrown`() {
        item("ruby")
        val reader = reader(root.resolve("plugins/NoSuchNexo"))

        assertNull(icon(reader, "nexo:ruby"))
        reader.files().use { assertNull(it.read(generic54, VanillaOverrides.MAX_PNG_BYTES)) }
    }

    @Test
    fun `an item Nexo does not know is unknown, a Nexo without the API is no reader`() {
        assertNull(reader().describe(id("nexo:ghost")))
        assertNull(NexoPackReader.create(loader, nexo, itemsClass = "com.nexomc.nexo.api.NoSuchItems"))
        assertNull(NexoPackReader.create(null, nexo))
    }

    @Test
    fun `a Nexo without NexoMeta or without ModelTexture still has icons by the item model`() {
        val ruby = PackTestFixtures.png(0x445566)
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf("assets/nexo/textures/item/ruby.png" to ruby))
        item("ruby")

        // no getNexoMeta() on the builder: no meta access, same reader
        val noMeta = assertNotNull(NexoPackReader.create(loader, nexo, NexoFakeBareItems::class.java.name, NexoFakeBareBuilder::class.java.name))
        assertNull(noMeta.describe(id("nexo:ruby"))?.model)
        assertContentEquals(ruby, icon(noMeta, "nexo:ruby"))
        // a ModelTexture class that is not there: the meta is read, the textures are not
        val noTexture = assertNotNull(
            NexoPackReader.create(loader, nexo, NexoFakeItems::class.java.name, NexoFakeBuilder::class.java.name, modelTextureClass = "x.NoModelTexture"),
        )
        assertEquals(emptyList(), noTexture.describe(id("nexo:ruby"))?.textures)
        assertContentEquals(ruby, icon(noTexture, "nexo:ruby"))
    }

    // --- vanilla menu textures ---------------------------------------------------------------------------------------

    private fun overrides(reader: NexoPackReader = reader()) = VanillaOverrides(listOf(VanillaOverrides.pluginSource(reader)))

    private fun VanillaOverrides.json() = JsonParser.parseString(runBlocking { overridesJson() }).asJsonObject.getAsJsonObject("overrides")

    @Test
    fun `a vanilla menu texture of the Nexo pack is found, in the zip as in the folder`() {
        val chest = PackTestFixtures.png(0x123456)
        val furnace = PackTestFixtures.png(0x654321)
        PackTestFixtures.writeZip(nexo.resolve("pack/pack.zip"), mapOf(generic54 to chest))
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf("assets/minecraft/textures/gui/container/furnace.png" to furnace))
        val overrides = overrides()

        assertEquals(setOf("generic_54.png", "furnace.png"), overrides.json().keySet())
        assertContentEquals(chest, runBlocking { overrides.texture("gui/container/generic_54") })
        assertContentEquals(furnace, runBlocking { overrides.texture("gui/container/furnace") })
    }

    @Test
    fun `a vanilla menu texture that does not decode is not an override`() {
        val chest = PackTestFixtures.png(0x123456)
        PackTestFixtures.writeZip(nexo.resolve("pack/pack.zip"), mapOf(generic54 to undecodable))
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf(
            "assets/minecraft/textures/gui/container/hopper.png" to undecodable,
            generic54 to chest,
        ))
        val overrides = overrides()

        assertEquals(setOf("generic_54.png"), overrides.json().keySet(), "hopper only exists undecodable; generic_54 falls through to the folder")
        assertContentEquals(chest, runBlocking { overrides.texture("gui/container/generic_54") })
        assertNull(runBlocking { overrides.texture("gui/container/hopper") })
    }

    @Test
    fun `no Nexo folder, no vanilla override`() {
        assertTrue(overrides(reader(root.resolve("plugins/NoSuchNexo"))).json().keySet().isEmpty())
    }

    // --- glyph bitmaps -----------------------------------------------------------------------------------------------

    @Test
    fun `a glyph bitmap is read from the source folder, namespace minecraft when the key has none`() {
        val heart = PackTestFixtures.png(0xFF0000)
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf(
            "assets/minecraft/textures/default/chat/heart.png" to heart,
            "assets/nexo/textures/glyphs/coin.png" to heart,
        ))

        assertContentEquals(heart, readNexoTexture(nexo, "minecraft:default/chat/heart.png"))
        assertContentEquals(heart, readNexoTexture(nexo, "default/chat/heart"))
        assertContentEquals(heart, readNexoTexture(nexo, "nexo:glyphs/coin"))
    }

    @Test
    fun `a glyph bitmap that is absent, does not decode, or climbs out of the folder is not served`() {
        PackTestFixtures.writeFolder(nexo.resolve("pack"), mapOf("assets/nexo/textures/glyphs/bad.png" to undecodable))
        Files.write(root.resolve("secret.png"), PackTestFixtures.png())

        assertNull(readNexoTexture(nexo, "nexo:glyphs/missing"))
        assertNull(readNexoTexture(nexo, "nexo:glyphs/bad"))
        assertNull(readNexoTexture(nexo, "nexo:../../../../../secret"))
        assertNull(readNexoTexture(root.resolve("plugins/NoSuchNexo"), "nexo:glyphs/coin"))
        assertNull(readNexoTexture(null, "nexo:glyphs/coin"))
    }

    /** One row of a glyph bitmap: a private-use character, built from its code point so the source holds none. */
    private fun cell(codePoint: Int) = String(Character.toChars(codePoint))

    @Test
    fun `the glyph reader follows the names of Nexo and leaves out a glyph it cannot read`() {
        NexoPlugin.glyphs = listOf(
            Glyph("heart", Key.key("minecraft", "default/chat/heart.png"), 8, listOf(cell(0xE000), cell(0xE001))),
            NexoBrokenGlyph(),
            Glyph("coin", Key.key("nexo", "glyphs/coin.png"), 9, listOf(cell(0xE002))),
        )
        val declarations = btcrenaud.gui.resourcepack.adapters.NexoGlyphReader.read(loader)

        assertEquals(listOf("nexo:heart", "nexo:coin"), declarations.map { it.id })
        assertEquals("minecraft:default/chat/heart.png", declarations.first().file)
        assertEquals(8, declarations.first().height)
        assertEquals(listOf(listOf(0xE000), listOf(0xE001)), declarations.first().cells)
    }

    // --- pack carrier ------------------------------------------------------------------------------------------------

    private fun guiZip(): Path = PackTestFixtures.writeZip(
        root.resolve("gui.zip"),
        mapOf(PackFingerprint.PATH to "stamp".toByteArray(), "assets/gui/font/title.json" to "{}".toByteArray()),
    )

    private val addResourcePack = NexoFakeEvent::class.java.getMethod("addResourcePack", File::class.java)

    @Test
    fun `the GUI zip is handed to the pre-generation event and the merge is the receipt`() {
        val zip = guiZip()
        val event = NexoFakeEvent(answer = true)
        var built = 0

        NexoCarrier.mergeInto(event, addResourcePack, zip) { built++ }

        assertEquals(zip.toFile(), event.received)
        assertEquals(1, built)
        assertNotNull(NexoCarrier().builtFingerprint())
        assertEquals(PackFingerprint.readFrom(zip), NexoCarrier().builtFingerprint())
    }

    @Test
    fun `a merge Nexo refuses or throws on gives no receipt and never throws`() {
        val zip = guiZip()
        var built = 0

        NexoCarrier.mergeInto(NexoFakeEvent(answer = false), addResourcePack, zip) { built++ }
        assertNull(NexoCarrier().builtFingerprint(), "Nexo answered false")

        NexoCarrier.mergeInto(NexoFakeEvent(answer = true), addResourcePack, zip) { built++ }
        assertNotNull(NexoCarrier().builtFingerprint())
        NexoCarrier.mergeInto(NexoFakeEvent(answer = true, failure = IllegalStateException("bad zip")), addResourcePack, zip) { built++ }
        assertNull(NexoCarrier().builtFingerprint(), "Nexo threw: the receipt of the previous build is not kept")
        assertEquals(1, built)
    }

    @Test
    fun `a zip that is not there is not offered`() {
        val event = NexoFakeEvent(answer = true)

        NexoCarrier.mergeInto(event, addResourcePack, root.resolve("missing.zip")) { error("no build") }

        assertNull(event.received)
    }

    @Test
    fun `the limit the reader keeps on a PNG is the one of the editor`() {
        // the decode guard reads the header before it allocates: a side above the editor's limit is not decoded
        assertEquals(1024, PngHeader.MAX_SIDE)
    }
}
