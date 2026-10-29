package btcrenaud.gui.editor.web

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Who a request acts for: the player whose `/tw omnigui editor` link opened the session, or nobody ([TOKEN]) for a
 * session opened with the long token. What an audit line names, and the only player `testMenuInGame` may target.
 */
internal data class EditorCaller(val playerId: UUID?) {
    /** The UUID, or `token`: never a name a client chose. */
    val auditName: String get() = playerId?.toString() ?: "token"

    companion object {
        val TOKEN = EditorCaller(null)
    }
}

/**
 * Whether the player a session is bound to may still use the editor. The host asks it before every request of a
 * bound session: a player who lost [EditorNames.PERMISSION_EDITOR] while online loses the session at once.
 */
internal interface EditorAccess {
    enum class Verdict {
        /** Online with the permission. */
        GRANTED,

        /** Online without the permission, or banned: the session must be closed. */
        REVOKED,

        /** The server did not answer in time: this request is refused, the session kept. */
        UNKNOWN,

        /**
         * Offline and not banned: a permission cannot be read off line, so the request is refused (`ownerOffline`) and
         * the session kept; it works again once the player is back and still has the permission.
         */
        OWNER_OFFLINE,
    }

    suspend fun check(playerId: UUID): Verdict

    /** Grants everyone: for tests, which have no server. */
    object Granted : EditorAccess {
        override suspend fun check(playerId: UUID) = Verdict.GRANTED
    }
}

/**
 * Folia: the player is looked up on the global region scheduler, and the permission read on the player's own
 * scheduler, never on a Ktor thread. A scheduler that never runs the task ends in [EditorAccess.Verdict.UNKNOWN].
 */
internal class SchedulerEditorAccess(private val plugin: Plugin) : EditorAccess {

    override suspend fun check(playerId: UUID): EditorAccess.Verdict = try {
        withTimeout(GlobalThread.TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                val answered = AtomicBoolean()
                val answer = { verdict: EditorAccess.Verdict ->
                    if (answered.compareAndSet(false, true)) continuation.resume(verdict)
                }
                val task = plugin.server.globalRegionScheduler.run(plugin) { _ ->
                    val player = plugin.server.getPlayer(playerId)
                    if (player == null || !player.isOnline) return@run answer(offlineVerdict(playerId))
                    // Retired: the player left between the two schedulers, so is offline.
                    val scheduled = player.scheduler.run(plugin, { _ ->
                        answer(
                            if (player.hasPermission(EditorNames.PERMISSION_EDITOR)) EditorAccess.Verdict.GRANTED
                            else EditorAccess.Verdict.REVOKED,
                        )
                    }, { answer(EditorAccess.Verdict.OWNER_OFFLINE) })
                    if (scheduled == null) answer(EditorAccess.Verdict.OWNER_OFFLINE)
                }
                continuation.invokeOnCancellation { task.cancel() }
            }
        }
    } catch (_: TimeoutCancellationException) {
        EditorAccess.Verdict.UNKNOWN
    }

    /** On the global thread: a banned player loses the session, any other offline player waits for their return. */
    private fun offlineVerdict(playerId: UUID): EditorAccess.Verdict =
        if (plugin.server.getOfflinePlayer(playerId).isBanned) EditorAccess.Verdict.REVOKED else EditorAccess.Verdict.OWNER_OFFLINE
}
