package btcrenaud.gui.editor.pack.carrier

import dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent
import org.bukkit.event.Event
import org.bukkit.event.Listener
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlyphLoadEventsTest {

    private val present = GlyphLoadEventsTest::class.java.classLoader
    private val absent = URLClassLoader(emptyArray(), null)
    private val listener = object : Listener {}
    private val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ ->
        error("unexpected call to Plugin.${method.name}")
    } as Plugin

    private val warnings = mutableListOf<String>()
    private val registered = mutableListOf<Pair<Class<out Event>, EventExecutor>>()
    private val loaded = mutableListOf<String>()

    /** An event the test can build: the constructors of the plugins' own ones refuse to run outside their plugin. */
    class Fired : Event() {
        override fun getHandlers() = throw UnsupportedOperationException()
    }

    private val fired = "ItemsAdder" to Fired::class.java.name

    private fun register(events: List<Pair<String, String>> = GlyphLoadEvents.EVENTS, loaderOf: (String) -> ClassLoader?) =
        GlyphLoadEvents.register(
            plugin, listener, { loaded += it }, { warnings += it }, loaderOf,
            { type, executor -> registered += type to executor }, events,
        )

    @Test
    fun `the events of the plugins that are installed are found, without a compile-time type`() {
        assertEquals(2, register { present })

        assertEquals(setOf(ItemsAdderLoadDataEvent::class.java.name, "net.momirealms.craftengine.bukkit.api.event.CraftEngineReloadEvent"), registered.map { it.first.name }.toSet())
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `an event that fires calls back with the name of its plugin, one of another class does not`() {
        register(listOf(fired)) { present }

        val executor = registered.single().second
        executor.execute(listener, Fired())
        executor.execute(listener, object : Event() {
            override fun getHandlers() = throw UnsupportedOperationException()
        })

        assertEquals(listOf("ItemsAdder"), loaded)
    }

    @Test
    fun `a plugin that is not installed is skipped without a word`() {
        assertEquals(0, register { null })

        assertTrue(registered.isEmpty())
        assertTrue(warnings.isEmpty())
    }

    /** What Paper hands out for a plugin disabled during startup: its jar is closed (L7 bench, ItemsAdder 5 without NativePackets). */
    private val closed = object : ClassLoader(null) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> =
            throw IllegalStateException("The plugin classloader for ItemsAdder has thrown a zip file error.")
    }

    @Test
    fun `a plugin whose class loader is closed is told and skipped, and the next plugin is still registered`() {
        assertEquals(1, register { name -> if (name == "ItemsAdder") closed else present })

        assertEquals(1, warnings.size)
        assertTrue("ItemsAdder" in warnings.single() && "zip file error" in warnings.single(), warnings.toString())
        assertEquals(listOf("net.momirealms.craftengine.bukkit.api.event.CraftEngineReloadEvent"), registered.map { it.first.name })
    }

    @Test
    fun `a plugin that lacks the event is told, and nothing is registered for it`() {
        assertEquals(1, register { name -> if (name == "ItemsAdder") absent else present })

        assertEquals(1, warnings.size)
        assertTrue("ItemsAdder" in warnings.single() && "ItemsAdderLoadDataEvent" in warnings.single(), warnings.toString())
        assertTrue(registered.none { it.first == ItemsAdderLoadDataEvent::class.java })
    }
}
