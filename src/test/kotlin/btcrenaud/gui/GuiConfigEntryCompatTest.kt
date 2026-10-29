package btcrenaud.gui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The constructors of `gui_config` before `buttonText` was added stay linkable for the extensions compiled against them. */
class GuiConfigEntryCompatTest {

    private val constructors = GuiConfigEntry::class.java.declaredConstructors

    @Test
    fun `the 21 parameter constructor of the previous release still exists and defaults the button text`() {
        val previous = assertNotNull(constructors.singleOrNull { it.parameterCount == 21 })
        val arguments = GuiConfigEntry::class.java.declaredConstructors
            .first { it.parameterCount == 22 && it.parameterTypes.last() == ButtonTextStyle::class.java }
            .parameterTypes.take(21).map { type -> defaultOf(type) }
        val entry = previous.newInstance(*arguments.toTypedArray()) as GuiConfigEntry
        assertEquals(ButtonTextStyle(), entry.buttonText)
    }

    @Test
    fun `the synthetic default-arguments twin of the previous constructor still exists`() {
        val twin = constructors.singleOrNull {
            it.parameterCount == 23 && it.parameterTypes[21] == Int::class.javaPrimitiveType &&
                it.parameterTypes[22].name == "kotlin.jvm.internal.DefaultConstructorMarker"
        }
        assertNotNull(twin, "the constructor an old extension calls when it omits arguments")
        // Every argument omitted: the mask has one bit per parameter.
        val ignored = twin.parameterTypes.take(21).map { defaultOf(it) }
        val entry = twin.newInstance(*ignored.toTypedArray(), (1 shl 21) - 1, null) as GuiConfigEntry
        assertEquals(GuiConfigEntry().id, entry.id)
        assertEquals(ButtonTextStyle(), entry.buttonText)
    }

    private fun defaultOf(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType -> false
        Int::class.javaPrimitiveType -> 1
        String::class.java -> ""
        List::class.java -> emptyList<String>()
        else -> GuiConfigEntry().let { reference ->
            // Var<String> and PackProviderChoice: take the value the primary constructor defaults to.
            GuiConfigEntry::class.java.declaredFields.firstOrNull { it.type == type }
                ?.also { it.isAccessible = true }?.get(reference)
        }
    }
}
