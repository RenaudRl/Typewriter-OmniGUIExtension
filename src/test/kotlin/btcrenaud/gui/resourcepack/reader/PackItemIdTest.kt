package btcrenaud.gui.resourcepack.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PackItemIdTest {

    @Test
    fun `a namespace and a path of the allowed characters are an id`() {
        listOf("default:cap", "nexo:ruby", "my.items-x:armor/ruby_helmet", "a:b", "${"n".repeat(64)}:${"p".repeat(128)}").forEach {
            assertEquals(it, PackItemId.parse(it)?.value, it)
        }
        val id = assertNotNull(PackItemId.parse("my_items:armor/ruby"))
        assertEquals("my_items", id.namespace)
        assertEquals("armor/ruby", id.path)
    }

    @Test
    fun `an id with capitals is an id, as Nexo names its items`() {
        // Nexo item ids keep the case of their config key (bench pass D: a capitalised Nexo item had no icon).
        listOf("nexo:Ruby_Sword", "Default:cap", "default:Cap", "MyItems:Armor/Ruby").forEach {
            assertEquals(it, PackItemId.parse(it)?.value, it)
        }
    }

    @Test
    fun `everything else is refused`() {
        listOf(
            "", "cap", ":cap", "default:", "default:cap\n", "default:cap\u0000", " default:cap",
            "../x:y", "a:../b", "a:b/../c", "a:..", "..:b", "a..b:c", "a:b..c", ".:b", "a:./b", "a:b/./c", "a:/b", "a:b/", "a:b//c",
            "a:b\\c", "a:b%2e%2e", "a:b c", "a:b:c", "a:b?x=1", "a:b#x", "é:b", "a:é",
            "${"n".repeat(65)}:p", "n:${"p".repeat(129)}",
        ).forEach { assertNull(PackItemId.parse(it), it.replace("\n", "\\n").replace("\u0000", "\\0")) }
        assertNull(PackItemId.parse(null))
    }
}
