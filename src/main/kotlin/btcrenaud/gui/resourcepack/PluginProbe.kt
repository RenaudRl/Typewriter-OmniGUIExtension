package btcrenaud.gui.resourcepack

import org.bukkit.Bukkit

/** Runtime detection of the optional plugins the GUI integrates with. */
object PluginProbe {

    /**
     * True when the plugin called [name] is installed and enabled.
     *
     * False without a running server (unit tests, shutdown) instead of an exception, so a caller
     * never has to guard it.
     */
    fun enabled(name: String): Boolean = try {
        Bukkit.getPluginManager().isPluginEnabled(name)
    } catch (_: RuntimeException) {
        false
    }

    /** The data folder of the plugin [name], or null when it is not installed. */
    fun dataFolder(name: String): java.nio.file.Path? = try {
        Bukkit.getPluginManager().getPlugin(name)?.dataFolder?.toPath()
    } catch (_: RuntimeException) {
        null
    }
}
