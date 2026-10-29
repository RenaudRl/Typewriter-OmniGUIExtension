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
}
