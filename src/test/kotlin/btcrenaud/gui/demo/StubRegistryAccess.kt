package btcrenaud.gui.demo

import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import org.bukkit.Keyed
import org.bukkit.Registry
import org.bukkit.inventory.MenuType
import java.lang.reflect.Proxy

/**
 * Lets `GuiType` (hence `MenuValidationService.validate`) load off-server: Bukkit's `Registry` statics need a
 * `RegistryAccess`, which only a running server provides. Every registry answers with an inert menu type, which is all
 * `InventoryType` keeps from them. Registered through META-INF/services in the test resources only.
 */
class StubRegistryAccess : RegistryAccess {
    private val loader = StubRegistryAccess::class.java.classLoader

    private val inert: Any = Proxy.newProxyInstance(loader, arrayOf(MenuType.Typed::class.java)) { self, method, args ->
        when (method.name) {
            "equals" -> self === args?.get(0)
            "hashCode" -> System.identityHashCode(self)
            "toString" -> "inert"
            else -> null
        }
    }

    @Suppress("UNCHECKED_CAST")
    private val registry: Registry<Keyed> = Proxy.newProxyInstance(loader, arrayOf(Registry::class.java)) { self, method, args ->
        when {
            method.name == "equals" -> self === args?.get(0)
            method.name == "hashCode" -> System.identityHashCode(self)
            method.returnType == Boolean::class.javaPrimitiveType -> false
            method.returnType.isAssignableFrom(MenuType::class.java) -> inert
            else -> null
        }
    } as Registry<Keyed>

    @Suppress("UNCHECKED_CAST")
    override fun <T : Keyed> getRegistry(type: Class<T>): Registry<T> = registry as Registry<T>

    @Suppress("UNCHECKED_CAST")
    override fun <T : Keyed> getRegistry(key: RegistryKey<T>): Registry<T> = registry as Registry<T>
}
