package btcrenaud.gui.editor.pack.carrier

import btcrenaud.gui.editor.pack.PackProviderChoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackCarriersTest {

    private val warnings = mutableListOf<String>()

    private fun resolve(choice: PackProviderChoice, vararg enabled: String) =
        PackCarriers.resolve(choice, { it in enabled }) { warnings += it }

    @Test
    fun `automatic picks CraftEngine, then Nexo, then ItemsAdder`() {
        assertEquals(PackProviderChoice.CRAFTENGINE, resolve(PackProviderChoice.AUTO, "ItemsAdder", "Nexo", "CraftEngine"))
        assertEquals(PackProviderChoice.NEXO, resolve(PackProviderChoice.AUTO, "ItemsAdder", "Nexo"))
        assertEquals(PackProviderChoice.ITEMSADDER, resolve(PackProviderChoice.AUTO, "ItemsAdder"))
    }

    @Test
    fun `no pack plugin is the Standalone pack`() {
        assertEquals(PackProviderChoice.STANDALONE, resolve(PackProviderChoice.AUTO))
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `forcing Standalone ignores the plugins that are there`() {
        assertEquals(PackProviderChoice.STANDALONE, resolve(PackProviderChoice.STANDALONE, "CraftEngine", "Nexo"))
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a forced plugin that is enabled wins over the automatic order`() {
        assertEquals(PackProviderChoice.ITEMSADDER, resolve(PackProviderChoice.ITEMSADDER, "CraftEngine", "ItemsAdder"))
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a forced plugin that is missing falls back to the automatic order and says so`() {
        assertEquals(PackProviderChoice.NEXO, resolve(PackProviderChoice.CRAFTENGINE, "Nexo"))
        assertEquals(1, warnings.size)
        assertTrue("CraftEngine" in warnings.single())
        assertEquals(PackProviderChoice.STANDALONE, resolve(PackProviderChoice.ITEMSADDER))
    }

    @Test
    fun `Standalone has no carrier`() {
        assertNull(PackCarriers.create(PackProviderChoice.STANDALONE))
        assertNull(PackCarriers.create(PackProviderChoice.AUTO))
    }

    // The CraftEngine and ItemsAdder API jars are on the test classpath, Nexo's is not (it is read by reflection).
    private val present = PackCarriersTest::class.java.classLoader
    private val absent = java.net.URLClassLoader(emptyArray(), null)

    @Test
    fun `the event classes of a plugin that has them are found, without initializing them`() {
        assertNull(PackCarriers.missingEventClass(PackProviderChoice.CRAFTENGINE, present))
        assertNull(PackCarriers.missingEventClass(PackProviderChoice.ITEMSADDER, present))
    }

    @Test
    fun `a missing event class is named before any listener is registered`() {
        assertEquals(NexoCarrier.PRE_PACK_EVENT, PackCarriers.missingEventClass(PackProviderChoice.NEXO, present))
        assertTrue(
            PackCarriers.missingEventClass(PackProviderChoice.CRAFTENGINE, absent)!!.endsWith("AsyncResourcePackCacheEvent"),
            "the first one that cannot be found",
        )
    }

    @Test
    fun `a plugin that lacks an event class falls back to Standalone with a warning, no NoClassDefFoundError`() {
        assertNull(PackCarriers.create(PackProviderChoice.NEXO, { warnings += it }, present))
        assertNull(PackCarriers.create(PackProviderChoice.ITEMSADDER, { warnings += it }, absent))

        assertEquals(2, warnings.size)
        assertTrue("Nexo" in warnings[0] && NexoCarrier.PRE_PACK_EVENT in warnings[0], warnings[0])
        assertTrue("ItemsAdder" in warnings[1] && "Standalone" in warnings[1], warnings[1])
    }

    @Test
    fun `a plugin whose events are all there gets its carrier`() {
        assertTrue(PackCarriers.create(PackProviderChoice.CRAFTENGINE, { warnings += it }, present) is CraftEngineCarrier)
        assertTrue(PackCarriers.create(PackProviderChoice.ITEMSADDER, { warnings += it }, present) is ItemsAdderCarrier)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a plugin with no class loader at all falls back with a warning`() {
        assertNull(PackCarriers.create(PackProviderChoice.CRAFTENGINE, { warnings += it }, null))
        assertEquals(1, warnings.size)
    }
}
