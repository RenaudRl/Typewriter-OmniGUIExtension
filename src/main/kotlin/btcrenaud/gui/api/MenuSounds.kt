package btcrenaud.gui.api

import com.typewritermc.core.interaction.InteractionContext
import com.typewritermc.engine.paper.utils.Sound
import com.typewritermc.engine.paper.utils.playSound
import org.bukkit.entity.Player
import java.util.concurrent.ConcurrentHashMap

/**
 * Plays a menu sound (open, close, click, scroll) through the engine's own `Sound`, which resolves the
 * id (plain key or sound entry), the source, the track, and the volume and pitch for this player.
 *
 * A failure is logged once per sound key, never swallowed: a broken menu sound used to stay silent for
 * the whole life of the server, with nothing in the log.
 */
internal object MenuSounds {

    private val warned: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun play(player: Player, sound: Sound, context: InteractionContext?, warn: (String) -> Unit) =
        guarded(sound, warn) { player.playSound(sound, context) }

    /**
     * The key the player is sent (`minecraft:block.note_block.pling`). `SoundId` has no `toString`:
     * printing it gives `DefaultSoundId@1f2e3d`, which is not a key and which Minecraft ignores.
     */
    fun keyOf(sound: Sound): String = runCatching { sound.soundId.namespacedKey?.toString() }.getOrNull() ?: "<unresolved>"

    internal fun guarded(sound: Sound, warn: (String) -> Unit, action: () -> Unit) {
        try {
            action()
        } catch (e: Exception) {
            val key = keyOf(sound)
            if (warned.add(key)) warn("[GUI] menu sound '$key' could not be played: $e")
        }
    }
}
