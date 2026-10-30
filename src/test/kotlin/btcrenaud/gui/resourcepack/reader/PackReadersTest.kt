package btcrenaud.gui.resourcepack.reader

import net.kyori.adventure.key.Key
import org.junit.Assume
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Stand-ins for the plugin classes, under names of their own so that they never shadow the real API on the test classpath.

/** `CraftEngineItems.byId(String)`: a non-null definition for the items it knows. */
object FakeCraftEngineItems {
    val asked = mutableListOf<String>()
    var known = setOf("default:cap")

    @JvmStatic
    fun byId(id: String): Any? {
        asked += id
        return if (id in known) Any() else null
    }
}

object FakeNexoItems {
    val asked = mutableListOf<String>()

    @JvmStatic
    fun itemFromId(id: String): FakeNexoBuilder? {
        asked += id
        return when (id) {
            "ruby" -> FakeNexoBuilder(Key.key("nexo", "ruby_model"))
            "plain" -> FakeNexoBuilder(null)
            else -> null
        }
    }
}

/** `byId` as an instance method: not the static one the reader calls. */
class FakeInstanceItems {
    fun byId(id: String): Any? = id
}

class FakeNexoBuilder(private val model: Key?) {
    fun getItemModel(): Key? = model
}

class FakeCustomStack(private val namespace: String, private val model: String?, private val textures: List<String>) {
    fun getNamespace(): String = namespace
    fun getModelPath(): String? = model
    fun getTextures(): List<*> = textures

    companion object {
        @JvmStatic
        fun isInRegistry(id: String): Boolean = id == "myitems:ruby" || id == "myitems:broken"

        @JvmStatic
        fun getInstance(id: String): FakeCustomStack? = when (id) {
            "myitems:ruby" -> FakeCustomStack("myitems", "item/ruby", listOf("item/ruby.png", "myitems/item/ruby_alt.png"))
            "myitems:broken" -> throw IllegalStateException("ItemsAdder is reloading")
            else -> null
        }
    }
}

/**
 * The readers: the names they call are the real ones (a name that disappears from the plugin makes `create` answer
 * "no reader", which fails these tests), and what they ask the plugin and the files is what the editor relies on.
 */
class PackReadersTest {

    private val folder: Path = createTempDirectory("omnigui-readers")
    private val loader: ClassLoader = javaClass.classLoader

    @AfterTest
    fun cleanUp() {
        folder.toFile().deleteRecursively()
    }

    private fun id(raw: String) = assertNotNull(PackItemId.parse(raw), raw)

    // --- Contract: the real names ----------------------------------------------------------------------------------

    @Test
    fun `contract - CraftEngine byId(String) is static on CraftEngineItems in the API this is built against`() {
        val reader = CraftEnginePackReader.create(loader, folder)

        assertNotNull(reader, "net.momirealms.craftengine.bukkit.api.CraftEngineItems.byId(String) is gone from craft-engine-bukkit")
        assertEquals("CraftEngine", reader.pluginName)
    }

    @Test
    fun `contract - ItemsAdder CustomStack has the five names the reader calls`() {
        val reader = ItemsAdderPackReader.create(loader, folder)

        assertNotNull(reader, "dev.lone.itemsadder.api.CustomStack lost isInRegistry, getInstance, getNamespace, getModelPath or getTextures")
        assertEquals("ItemsAdder", reader.pluginName)
    }

    @Test
    fun `contract - Nexo NexoItems and ItemBuilder have the names javap shows in nexo-1_29_1`() {
        val reader = NexoPackReader.create(loader, folder)

        assertNotNull(reader, "com.nexomc.nexo.api.NexoItems.itemFromId(String) or ItemBuilder.getItemModel() is not where the reader looks")
        assertEquals("Nexo", reader.pluginName)
    }

    @Test
    fun `contract - a class, a method or a static modifier that is not there is no reader, never an exception`() {
        assertNull(CraftEnginePackReader.create(loader, folder, itemsClass = "net.momirealms.NoSuchItems"))
        assertNull(CraftEnginePackReader.create(loader, folder, itemsClass = FakeNexoBuilder::class.java.name), "no byId")
        assertNull(NexoPackReader.create(loader, folder, itemsClass = "x.NoSuch"))
        assertNull(NexoPackReader.create(loader, folder, itemBuilderClass = "x.NoSuch"))
        assertNull(CraftEnginePackReader.create(loader, folder, itemsClass = FakeInstanceItems::class.java.name), "byId must be static")
        assertNull(NexoPackReader.create(loader, folder, itemsClass = FakeNexoBuilder::class.java.name), "no itemFromId")
        assertNull(ItemsAdderPackReader.create(loader, folder, stackClass = "x.NoSuch"))
        assertNull(ItemsAdderPackReader.create(loader, folder, stackClass = FakeNexoBuilder::class.java.name))
        // the plugin is not enabled: no loader, no data folder
        assertNull(CraftEnginePackReader.create(null, folder))
        assertNull(NexoPackReader.create(null, folder))
        assertNull(ItemsAdderPackReader.create(loader, null))
    }

    @Test
    fun `contract - the class is looked up with the loader it is given and not initialized`() {
        val asked = mutableListOf<String>()
        val recording = object : ClassLoader(null) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> {
                asked += name
                throw ClassNotFoundException(name)
            }
        }

        assertNull(CraftEnginePackReader.create(recording, folder))
        assertNull(NexoPackReader.create(recording, folder))
        assertNull(ItemsAdderPackReader.create(recording, folder))

        assertEquals(
            listOf(CraftEnginePackReader.ITEMS_CLASS, NexoPackReader.ITEMS_CLASS, ItemsAdderPackReader.STACK_CLASS),
            asked,
        )
    }

    // --- Discovery -------------------------------------------------------------------------------------------------

    @Test
    fun `discovery - only the plugins that are found, in the order of the pack choice`() {
        val plugin = PackPlugin(loader, folder)

        assertEquals(
            listOf("CraftEngine", "Nexo", "ItemsAdder"),
            PackReaders.discover { plugin }.map { it.pluginName },
        )
        assertEquals(listOf("Nexo"), PackReaders.discover { if (it == "Nexo") plugin else null }.map { it.pluginName })
        assertTrue(PackReaders.discover { null }.isEmpty())
        assertTrue(PackReaders.discover { PackPlugin(ClassLoader.getPlatformClassLoader(), folder) }.isEmpty(), "plugins whose classes are not there")
    }

    // --- CraftEngine -----------------------------------------------------------------------------------------------

    private fun craftEngine() = assertNotNull(CraftEnginePackReader.create(loader, folder, FakeCraftEngineItems::class.java.name))

    @Test
    fun `CraftEngine - an item the plugin knows has a hint, any other is unknown`() {
        val reader = craftEngine()
        FakeCraftEngineItems.asked.clear()

        assertNotNull(reader.describe(id("default:cap")))
        assertNull(reader.describe(id("default:nothing")))
        assertEquals(listOf("default:cap", "default:nothing"), FakeCraftEngineItems.asked)
    }

    @Test
    fun `CraftEngine - the icon comes from the generated zip, then from the resource bundles`() {
        val icon = PackTestFixtures.png(0xAA0000)
        val bundle = PackTestFixtures.png(0x00BB00)
        PackTestFixtures.writeZip(folder.resolve("generated/resource_pack.zip"), PackTestFixtures.capPack(icon))
        PackTestFixtures.writeFolder(
            folder.resolve("resources/mybundle/resourcepack"),
            mapOf(
                "assets/minecraft/textures/item/custom/cap.png" to bundle,
                "assets/default/textures/item/only_in_bundle.png" to bundle,
            ),
        )
        val files = craftEngine().files()

        assertContentEquals(icon, PackIconResolver.icon(files, id("default:cap"), PackItemHint()))
        assertContentEquals(bundle, PackIconResolver.icon(files, id("default:only_in_bundle"), PackItemHint()))
    }

    @Test
    fun `CraftEngine - a pack that is not built yet is no source, not an error`() {
        assertNull(PackIconResolver.icon(craftEngine().files(), id("default:cap"), PackItemHint()))
    }

    // --- Nexo ------------------------------------------------------------------------------------------------------

    private fun nexo() = assertNotNull(
        NexoPackReader.create(loader, folder, FakeNexoItems::class.java.name, FakeNexoBuilder::class.java.name),
    )

    @Test
    fun `Nexo - the item model of the builder is the hint, and only the nexo namespace is asked`() {
        val reader = nexo()
        FakeNexoItems.asked.clear()

        assertEquals("nexo:ruby_model", reader.describe(id("nexo:ruby"))?.model)
        assertNull(reader.describe(id("nexo:plain"))?.model)
        assertNotNull(reader.describe(id("nexo:plain")), "known, without a model")
        assertNull(reader.describe(id("nexo:unknown")))
        assertNull(reader.describe(id("default:ruby")), "another namespace is not Nexo's")
        assertEquals(listOf("ruby", "plain", "plain", "unknown"), FakeNexoItems.asked)
    }

    @Test
    fun `Nexo - the icon is read from pack zip, then from the pack folder`() {
        val icon = PackTestFixtures.png(0x123456)
        PackTestFixtures.writeZip(
            folder.resolve("pack/pack.zip"),
            mapOf(
                "assets/nexo/items/ruby.json" to """{"model":{"type":"minecraft:model","model":"nexo:ruby_model"}}""".toByteArray(),
                "assets/nexo/models/ruby_model.json" to """{"parent":"item/generated","textures":{"layer0":"nexo:item/ruby"}}""".toByteArray(),
                "assets/nexo/textures/item/ruby.png" to icon,
            ),
        )
        PackTestFixtures.writeFolder(folder.resolve("pack"), mapOf("assets/nexo/textures/item/loose.png" to icon))
        val reader = nexo()

        reader.files().use { assertContentEquals(icon, PackIconResolver.icon(it, id("nexo:ruby"), reader.describe(id("nexo:ruby"))!!)) }
        reader.files().use { assertContentEquals(icon, PackIconResolver.icon(it, id("nexo:loose"), reader.describe(id("nexo:plain"))!!)) }
    }

    @Test
    fun `Nexo - a pack folder that is a link leads outside the data folder, zip and loose files alike, and is refused`() {
        val icon = PackTestFixtures.png(0x123456)
        val elsewhere = PackTestFixtures.writeFolder(folder.resolve("elsewhere/pack"), mapOf("assets/nexo/textures/item/loose.png" to icon))
        PackTestFixtures.writeZip(elsewhere.resolve("pack.zip"), mapOf("assets/nexo/textures/item/zipped.png" to icon))
        val nexoData = Files.createDirectories(folder.resolve("nexo"))
        val pack = nexoData.resolve("pack")
        Assume.assumeTrue("this system lets the test create no link", PackTestFixtures.link(pack, elsewhere))
        try {
            val reader = NexoPackReader.create(loader, nexoData, FakeNexoItems::class.java.name, FakeNexoBuilder::class.java.name)!!

            // the control: reached without the link, the same files are served
            DirectoryPackFiles(elsewhere).use { assertContentEquals(icon, it.read("assets/nexo/textures/item/loose.png", 1024)) }
            reader.files().use {
                assertNull(it.read("assets/nexo/textures/item/loose.png", 1024), "a linked pack folder")
                assertNull(it.read("assets/nexo/textures/item/zipped.png", 1024), "the pack.zip behind a linked pack folder")
            }
        } finally {
            Files.deleteIfExists(pack)
        }
    }

    @Test
    fun `Nexo - a pack zip that is a link is refused`() {
        val icon = PackTestFixtures.png(0x123456)
        val outside = PackTestFixtures.writeZip(folder.resolve("elsewhere/outside.zip"), mapOf("assets/nexo/textures/item/zipped.png" to icon))
        val pack = Files.createDirectories(folder.resolve("nexo/pack"))
        val link = pack.resolve("pack.zip")
        Assume.assumeTrue("this system lets the test create no file link", PackTestFixtures.link(link, outside))
        try {
            val reader = NexoPackReader.create(loader, folder.resolve("nexo"), FakeNexoItems::class.java.name, FakeNexoBuilder::class.java.name)!!

            reader.files().use { assertNull(it.read("assets/nexo/textures/item/zipped.png", 1024), "a linked pack.zip") }
        } finally {
            Files.deleteIfExists(link)
        }
    }

    // --- ItemsAdder ------------------------------------------------------------------------------------------------

    private fun itemsAdder() = assertNotNull(ItemsAdderPackReader.create(loader, folder, FakeCustomStack::class.java.name))

    @Test
    fun `ItemsAdder - the model and the textures of the stack are the hint, qualified with its namespace`() {
        val hint = assertNotNull(itemsAdder().describe(id("myitems:ruby")))

        assertEquals("myitems:item/ruby", hint.model)
        assertEquals(listOf("myitems:item/ruby.png", "myitems:myitems/item/ruby_alt.png", "myitems:item/ruby_alt.png"), hint.textures)
        assertNull(itemsAdder().describe(id("myitems:unknown")))
    }

    @Test
    fun `ItemsAdder - an exception of the plugin goes up to the caller, which treats it as transient`() {
        val failure = runCatching { itemsAdder().describe(id("myitems:broken")) }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals("ItemsAdder is reloading", failure.cause?.message)
    }

    @Test
    fun `ItemsAdder - the icon is read from the content packs, then from the generated pack, never undecodable`() {
        val icon = PackTestFixtures.png(0x654321)
        val generated = PackTestFixtures.png(0x0000FF)
        PackTestFixtures.writeFolder(
            folder.resolve("contents"),
            mapOf(
                // ItemsAdder 5: contents/<pack>/resourcepack/assets/<namespace>/...
                "myitems/resourcepack/assets/myitems/textures/item/ruby.png" to icon,
                "myitems/resourcepack/assets/myitems/models/item/ruby.json" to """{"textures":{"layer0":"myitems:item/ruby"}}""".toByteArray(),
            ),
        )
        // generated.zip is protected by ItemsAdder: what it holds may not decode, and must then never be served
        PackTestFixtures.writeZip(
            folder.resolve("output/generated.zip"),
            mapOf(
                "assets/myitems/textures/item/ruby_alt.png" to generated,
                "assets/myitems/textures/item/ruby.png" to PackTestFixtures.pngUndecodable(),
                "assets/myitems/textures/item/locked.png" to PackTestFixtures.pngUndecodable(),
            ),
        )
        val reader = itemsAdder()
        val hint = reader.describe(id("myitems:ruby"))!!

        reader.files().use { assertContentEquals(icon, PackIconResolver.icon(it, id("myitems:ruby"), hint)) }
        reader.files().use { assertContentEquals(generated, PackIconResolver.icon(it, id("myitems:ruby_alt"), PackItemHint(textures = listOf("myitems:item/ruby_alt.png")))) }
        reader.files().use { assertNull(PackIconResolver.icon(it, id("myitems:locked"), PackItemHint(textures = listOf("myitems:item/locked.png"))), "an undecodable PNG is absent") }
    }

    @Test
    fun `ItemsAdder - a contents folder that is a link leads outside the data folder and serves no icon`() {
        val icon = PackTestFixtures.png(0x654321)
        val elsewhere = PackTestFixtures.writeFolder(
            folder.resolve("elsewhere/contents"),
            mapOf(
                "myitems/resourcepack/assets/myitems/textures/item/ruby.png" to icon,
                "raw/resourcepack/assets/raw/textures/item/b.png" to icon,
            ),
        )
        val data = Files.createDirectories(folder.resolve("itemsadder"))
        val contents = data.resolve("contents")
        Assume.assumeTrue("this system lets the test create no link", PackTestFixtures.link(contents, elsewhere))
        try {
            val reader = assertNotNull(ItemsAdderPackReader.create(loader, data, FakeCustomStack::class.java.name))

            // the control: reached without the link, the same files are served
            ItemsAdderContentFiles(elsewhere).use { assertContentEquals(icon, it.read("assets/myitems/textures/item/ruby.png", 1024)) }
            reader.files().use {
                assertNull(it.read("assets/myitems/textures/item/ruby.png", 1024), "a linked contents folder")
                assertNull(it.read("assets/raw/textures/item/b.png", 1024), "a raw resource pack behind a linked contents folder")
            }
        } finally {
            Files.deleteIfExists(contents)
        }
    }

    @Test
    fun `ItemsAdder - a pack folder that links to another folder of the data folder is refused`() {
        val icon = PackTestFixtures.png(0x123456)
        val data = Files.createDirectories(folder.resolve("itemsadder-ns"))
        val storage = PackTestFixtures.writeFolder(data.resolve("storage"), mapOf("resourcepack/assets/myitems/textures/item/ruby.png" to icon))
        val contents = Files.createDirectories(data.resolve("contents"))
        val namespace = contents.resolve("myitems")
        Assume.assumeTrue("this system lets the test create no link", PackTestFixtures.link(namespace, storage))
        try {
            // the control: the same files are served from a real namespace folder
            PackTestFixtures.writeFolder(contents.resolve("real"), mapOf("resourcepack/assets/real/textures/item/ruby.png" to icon))
            ItemsAdderContentFiles(contents, data).use {
                assertContentEquals(icon, it.read("assets/real/textures/item/ruby.png", 1024))
                assertNull(it.read("assets/myitems/textures/item/ruby.png", 1024), "a pack folder that is a link")
            }
        } finally {
            Files.deleteIfExists(namespace)
        }
    }

    @Test
    fun `data folders that do not exist are no sources`() {
        val missing = folder.resolve("none")
        assertTrue(Files.notExists(missing))

        assertNull(PackIconResolver.icon(assertNotNull(NexoPackReader.create(loader, missing, FakeNexoItems::class.java.name, FakeNexoBuilder::class.java.name)).files(), id("nexo:ruby"), PackItemHint()))
        assertNull(PackIconResolver.icon(assertNotNull(ItemsAdderPackReader.create(loader, missing, FakeCustomStack::class.java.name)).files(), id("myitems:ruby"), PackItemHint()))
    }
}
