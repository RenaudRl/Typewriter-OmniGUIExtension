package btcrenaud.gui.editor.web

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Lets a `publish` answer BEFORE the host dies.
 *
 * Typewriter's `publish()` ends with a reload of the whole plugin, and that reload stops this extension (and with it
 * the host) before `publish()` returns: the reply would be written to a socket that is already being cut. A publish
 * therefore waits on its own result AND on the gate; when the host is about to stop, [announceAndAwaitDelivery] releases
 * every waiting publish with a "reloading" reply and holds the stop until the sockets have written those replies
 * ([delivered]), or [timeoutMillis] has passed.
 */
internal class ReloadGate {
    private val waiting = ConcurrentHashMap.newKeySet<CompletableDeferred<Unit>>()

    @Volatile
    private var undelivered: CountDownLatch? = null

    /** A publish starts: completes when the host is about to stop. Pair with [leave]. */
    fun enter(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { waiting += it }

    fun leave(waiter: CompletableDeferred<Unit>) {
        waiting -= waiter
    }

    /** Releases every waiting publish, then blocks until each reply was handed to its socket. No-op without a waiting publish. */
    fun announceAndAwaitDelivery(timeoutMillis: Long) {
        val released = waiting.toList()
        if (released.isEmpty()) return
        val latch = CountDownLatch(released.size)
        undelivered = latch
        released.forEach { it.complete(Unit) }
        latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
    }

    /** The reply of a released publish was written (or its socket is gone). */
    fun delivered() {
        undelivered?.countDown()
    }
}
