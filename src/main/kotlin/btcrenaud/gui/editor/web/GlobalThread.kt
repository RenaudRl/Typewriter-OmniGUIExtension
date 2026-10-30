package btcrenaud.gui.editor.web

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.bukkit.plugin.Plugin
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The only door from the editor's Ktor threads to the Bukkit API: [run] executes [block] on the global region
 * scheduler and hands the result back. Reading a plugin's state (`isPluginEnabled`, the online players, the registries)
 * is Bukkit; no Ktor thread calls it directly (Folia: a foreign thread has no business there).
 *
 * Only what is safe on the global region may go through it: server-wide reads, never a block, an entity or a world.
 */
internal interface GlobalThread {
    suspend fun <T> run(block: () -> T): T

    /** Schedules [block] on the global region and returns; no time limit, nobody waits for the result. Inline by default (tests). */
    fun fire(block: () -> Unit) = block()

    /** Runs the block where it is called: for tests, which have no server. */
    object Inline : GlobalThread {
        override suspend fun <T> run(block: () -> T): T = block()
    }

    companion object {
        /** A scheduler that never runs the task (plugin disabling, server stopping) must not hold a request forever. */
        const val TIMEOUT_MILLIS = 5_000L
    }
}

internal class SchedulerGlobalThread(private val plugin: Plugin) : GlobalThread {
    override fun fire(block: () -> Unit) {
        plugin.server.globalRegionScheduler.run(plugin) { _ -> block() }
    }

    override suspend fun <T> run(block: () -> T): T = withTimeout(GlobalThread.TIMEOUT_MILLIS) {
        suspendCancellableCoroutine { continuation ->
            val task = plugin.server.globalRegionScheduler.run(plugin) { _ ->
                try {
                    continuation.resume(block())
                } catch (failure: Throwable) {
                    continuation.resumeWithException(failure)
                }
            }
            continuation.invokeOnCancellation { task.cancel() }
        }
    }
}
