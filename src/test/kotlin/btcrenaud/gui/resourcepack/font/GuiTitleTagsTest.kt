package btcrenaud.gui.resourcepack.font

import btcrenaud.gui.editor.assets.MagicDigitFontGenerator
import btcrenaud.gui.viewport.ViewportTitle
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The tags of every GUI text. CraftEngine's own `ImageTag` and `ShiftTag` extend a TagResolver that CraftEngine
 * relocated, so they can never be handed to MiniMessage: the titles must not go looking for them.
 */
class GuiTitleTagsTest {

    private fun plain(template: String): String = PlainTextComponentSerializer.plainText()
        .serialize(MiniMessage.miniMessage().deserialize(template, *GuiTitleTags.resolvers().toTypedArray()))

    @Test
    fun `shift is the tag of the extension, whatever pack plugin is installed`() {
        assertEquals(MagicDigitFontGenerator.spaceChar(4), plain("<shift:4>"))
    }

    @Test
    fun `the gui tags are all resolved`() {
        val resolvers = GuiTitleTags.resolvers()

        for (tag in listOf("shift", GuiLineSpec.TAG, ViewportTitle.TAG)) {
            assertTrue(resolvers.any { it.has(tag) }, "<$tag> is resolved")
        }
    }

    @Test
    fun `the CraftEngine path is gone, it never answers`() {
        @Suppress("DEPRECATION")
        assertFalse(GuiTitleTags.usesCraftEngine())
    }

    @Test
    fun `the titles do not reach for CraftEngine's tag classes nor look its plugin up`() {
        // Without a server there is no CraftEngine to fall back on, so the old code could not be told apart by its
        // result: the class itself must no longer name what only the dead path used.
        val bytecode = String(GuiTitleTags::class.java.getResourceAsStream("GuiTitleTags.class")!!.readBytes(), Charsets.ISO_8859_1)

        for (reference in listOf("momirealms", "ImageTag", "ShiftTag", "org/bukkit/Bukkit", "getPlugin")) {
            assertFalse(reference in bytecode, "GuiTitleTags still refers to '$reference'")
        }
    }
}
