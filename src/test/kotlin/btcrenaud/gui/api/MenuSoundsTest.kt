package btcrenaud.gui.api

import com.typewritermc.engine.paper.utils.DefaultSoundId
import com.typewritermc.engine.paper.utils.Sound
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A menu sound is identified by the key the author wrote, and a failure is logged once. The playback
 * itself (the engine's `Sound.play` on a real `Player`) cannot run here: it is checked on a server.
 */
class MenuSoundsTest {

    private fun menuSound(key: String) = Sound(soundId = DefaultSoundId(key))

    @Test
    fun `the key of a menu sound is its namespaced key, not the text of the id object`() {
        assertEquals("minecraft:block.note_block.pling", MenuSounds.keyOf(menuSound("minecraft:block.note_block.pling")))
        assertEquals("minecraft:ui.button.click", MenuSounds.keyOf(menuSound("ui.button.click")))
    }

    @Test
    fun `a failing playback is logged once per key, not swallowed and not repeated`() {
        val logged = mutableListOf<String>()
        val boom = { throw IllegalStateException("boom") }

        repeat(3) { MenuSounds.guarded(menuSound("minecraft:entity.once"), { logged += it }, boom) }
        MenuSounds.guarded(menuSound("minecraft:entity.twice"), { logged += it }, boom)

        assertEquals(2, logged.size)
        assertTrue(logged[0].contains("minecraft:entity.once") && logged[0].contains("boom"))
    }

    @Test
    fun `a playback that succeeds logs nothing`() {
        val logged = mutableListOf<String>()

        MenuSounds.guarded(menuSound("minecraft:entity.fine"), { logged += it }) { }

        assertEquals(emptyList(), logged)
    }
}
