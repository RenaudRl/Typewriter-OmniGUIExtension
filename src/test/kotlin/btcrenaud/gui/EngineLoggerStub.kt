package btcrenaud.gui

import org.bukkit.plugin.java.JavaPlugin
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.dsl.module
import java.util.logging.Logger

/**
 * Gives the engine a `logger` outside a server: `com.typewritermc.engine.paper.logger` reads
 * `plugin.logger` from Koin, which is absent in tests. The plugin is allocated without running its
 * constructor (a `JavaPlugin` refuses to be built outside Paper's plugin loader).
 */
object EngineLoggerStub {

    @Synchronized
    fun install() {
        if (GlobalContext.getOrNull() != null) return
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null)
        val plugin = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, Class.forName("com.typewritermc.engine.paper.TypewriterPaperPlugin")) as JavaPlugin
        JavaPlugin::class.java.getDeclaredField("logger").apply { isAccessible = true }
            .set(plugin, Logger.getLogger("gui-test"))
        startKoin { modules(module { single<JavaPlugin> { plugin } }) }
    }
}
