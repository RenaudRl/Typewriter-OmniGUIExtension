package btcrenaud.gui.editor.pack.carrier

import com.typewritermc.engine.paper.logger
import org.bukkit.Bukkit
import org.bukkit.event.Event
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin

/**
 * Tells when ItemsAdder or CraftEngine has loaded its data: that is when their glyphs become readable. They load
 * asynchronously after their `PluginEnableEvent`, so the snapshot taken by a build that ran before is empty.
 *
 * Both events are reached by name and registered without a compile-time type, after a class probe, so a plugin
 * that lacks one is told once and never costs a `NoClassDefFoundError`.
 * API (read from the jars): ItemsAdder 4.0.17 `ItemsAdderLoadDataEvent`, CraftEngine 26.9.1 `CraftEngineReloadEvent`
 * (`isFirstReload()`). Nexo has no such event; its glyphs are read at each build.
 * shortcut: that CraftEngine fires it once its fonts are loaded is not verified, to prove on the bench.
 */
internal object GlyphLoadEvents {

    /** Plugin name and the event it fires once its data is loaded. */
    val EVENTS = listOf(
        "ItemsAdder" to "dev.lone.itemsadder.api.Events.ItemsAdderLoadDataEvent",
        "CraftEngine" to "net.momirealms.craftengine.bukkit.api.event.CraftEngineReloadEvent",
    )

    /**
     * Registers [listener] for the events of the plugins installed ([loaderOf] knows a class loader for them), and calls
     * [onLoaded] when one fires. Unregister with `HandlerList.unregisterAll(listener)`. Returns how many were registered.
     */
    fun register(
        plugin: Plugin,
        listener: Listener,
        onLoaded: (pluginName: String) -> Unit,
        warn: (String) -> Unit = { logger.warning(it) },
        loaderOf: (String) -> ClassLoader? = { name -> Bukkit.getPluginManager().getPlugin(name)?.takeIf { it.isEnabled }?.javaClass?.classLoader },
        registerEvent: (Class<out Event>, EventExecutor) -> Unit = { type, executor ->
            Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.MONITOR, executor, plugin)
        },
        events: List<Pair<String, String>> = EVENTS,
    ): Int {
        var registered = 0
        for ((pluginName, eventName) in events) {
            val loader = loaderOf(pluginName) ?: continue
            val type = try {
                Class.forName(eventName, false, loader).asSubclass(Event::class.java)
            } catch (_: ClassNotFoundException) {
                null
            } catch (_: LinkageError) {
                null
            } catch (failure: RuntimeException) {
                // The loader of a plugin disabled during startup is closed: Paper throws "The plugin classloader for
                // ItemsAdder has thrown a zip file error" (L7 bench, ItemsAdder 5 without NativePackets). Never fatal.
                warn("[GUI] $pluginName cannot be read now ($failure): its glyphs are read at the next pack build only.")
                continue
            }
            if (type == null) {
                warn("[GUI] $pluginName lacks $eventName (an older version?): its glyphs are read at the next pack build only.")
                continue
            }
            registerEvent(type, EventExecutor { _, event -> if (type.isInstance(event)) onLoaded(pluginName) })
            registered++
        }
        return registered
    }
}
