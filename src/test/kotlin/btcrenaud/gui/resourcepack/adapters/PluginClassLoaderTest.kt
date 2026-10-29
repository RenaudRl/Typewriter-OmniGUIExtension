package btcrenaud.gui.resourcepack.adapters

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The classes of a pack plugin are looked up with the loader of that plugin: the loader of the extension does not
 * see them. A loader that refuses everything stands in for it, and records what it was asked for.
 */
class PluginClassLoaderTest {

    private class RefusingLoader : ClassLoader(null) {
        val asked = mutableListOf<String>()

        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            asked += name
            throw ClassNotFoundException(name)
        }
    }

    @Test
    fun `the Nexo reader asks the loader it is given for the Nexo plugin class`() {
        val loader = RefusingLoader()

        assertFailsWith<ClassNotFoundException> { NexoGlyphReader.read(loader) }

        assertEquals(listOf("com.nexomc.nexo.NexoPlugin"), loader.asked)
    }

    @Test
    fun `the CraftEngine reader asks the loader it is given for the CraftEngine class`() {
        val loader = RefusingLoader()

        assertFailsWith<ClassNotFoundException> { craftEngineFontManager(loader) }

        assertEquals(listOf("net.momirealms.craftengine.core.plugin.CraftEngine"), loader.asked)
    }

    @Test
    fun `without the plugin there is no loader and nothing is looked up`() {
        val nexo = assertFailsWith<IllegalStateException> { NexoGlyphReader.read(null) }
        val craftEngine = assertFailsWith<IllegalStateException> { craftEngineFontManager(null) }

        assertTrue("not enabled" in nexo.message.orEmpty() && "not enabled" in craftEngine.message.orEmpty())
    }
}
