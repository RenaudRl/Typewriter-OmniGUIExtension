package btcrenaud.gui.editor.web

import btcrenaud.gui.OpenGuiActionEntry
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.typewritermc.core.entries.Query
import com.typewritermc.core.interaction.context
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** What the editor asks of a running server to test a menu on a real player. */
internal interface InGameTest {
    /** `{"success":true,"players":[{uuid,name}]}`. */
    suspend fun listOnlinePlayers(): String

    /**
     * Opens the staged menu [entryId] on the player [playerId] (a UUID); `{"success":true|false,...}`. The dispatcher only
     * ever passes the player the session is bound to.
     */
    suspend fun openMenu(entryId: String, playerId: String): String
}

/**
 * Opens a real staged Typewriter menu on a connected player, for editor QA.
 *
 * It does not emulate extension resolvers in a fake context: the player, Query, FactDatabase and MenuSessionService are
 * the same objects an actual interaction uses. Folia: the player is looked up on the global region scheduler, and the
 * menu is opened on that player's own scheduler ([org.bukkit.entity.Player.getScheduler]); no Ktor thread touches Bukkit,
 * and a task that never runs (plugin disabling, player gone) ends the request after [TIMEOUT_MILLIS].
 */
internal class InGameTestService(private val plugin: Plugin) : InGameTest {

    override suspend fun listOnlinePlayers(): String = onGlobalThread { resume ->
        val players = JsonArray()
        Bukkit.getOnlinePlayers().sortedBy { it.name.lowercase() }.forEach { player ->
            players.add(JsonObject().apply {
                addProperty("uuid", player.uniqueId.toString())
                addProperty("name", player.name)
            })
        }
        resume(JsonObject().apply {
            addProperty("success", true)
            add("players", players)
        }.toString())
    }

    override suspend fun openMenu(entryId: String, playerId: String): String {
        val uuid = parsePlayerId(playerId) ?: return failure("invalidPlayer", "Invalid player UUID")
        return onGlobalThread { resume ->
            val player = Bukkit.getPlayer(uuid)
            if (player == null || !player.isOnline) {
                resume(failure("playerOffline", "Player not online"))
                return@onGlobalThread
            }
            val scheduled = player.scheduler.run(plugin, { _ ->
                val entry = Query.find<OpenGuiActionEntry>().firstOrNull { it.id == entryId }
                if (entry == null) {
                    resume(failure("notLoaded", "Entry is not a loaded open_gui entry"))
                    return@run
                }
                runCatching { entry.openFor(player, context(), targetViewId = null, pushHistory = true) }
                    .onSuccess {
                        resume(JsonObject().apply {
                            addProperty("success", true)
                            addProperty("entryId", entryId)
                            addProperty("player", player.name)
                        }.toString())
                    }
                    .onFailure {
                        logger.warning("[OmniGUI] The editor could not open '${entryId.forLog()}' in game: ${it.javaClass.simpleName}: ${it.message.orEmpty().forLog()}")
                        resume(failure("openFailed", "Could not open the menu"))
                    }
            }, { resume(failure("playerOffline", "Player left before the menu could open")) })
            // `null`: the player was removed before the task could be scheduled.
            if (scheduled == null) resume(failure("playerOffline", "Player left before the menu could open"))
        }
    }

    /** Runs [block] on the global region scheduler; it calls `resume` exactly once (later calls are ignored). */
    private suspend fun onGlobalThread(block: (resume: (String) -> Unit) -> Unit): String = withTimeout(TIMEOUT_MILLIS) {
        suspendCancellableCoroutine { continuation ->
            val answered = AtomicBoolean()
            val answer = { text: String -> if (answered.compareAndSet(false, true)) continuation.resume(text) }
            val task = Bukkit.getGlobalRegionScheduler().run(plugin) { _ ->
                runCatching { block(answer) }.onFailure {
                    logger.warning("[OmniGUI] An editor test failed: ${it.javaClass.simpleName}: ${it.message.orEmpty().forLog()}")
                    answer(failure("internal", "Test failed"))
                }
            }
            continuation.invokeOnCancellation { task.cancel() }
        }
    }

    companion object {
        const val TIMEOUT_MILLIS = 5_000L

        /** The player of a `playerId`, or null when it is not a UUID. */
        fun parsePlayerId(playerId: String): UUID? = runCatching { UUID.fromString(playerId) }.getOrNull()

        /** `{"success":false,"error":<stable code>,"message":<protocol text>}`; never the detail of an exception. */
        fun failure(code: String, message: String): String = JsonObject().apply {
            addProperty("success", false)
            addProperty("error", code)
            addProperty("message", message)
        }.toString()
    }
}
