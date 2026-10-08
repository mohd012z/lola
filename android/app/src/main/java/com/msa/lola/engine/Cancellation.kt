package com.msa.lola.engine

import java.util.concurrent.CopyOnWriteArrayList

/**
 * P45 — a cancellation token (thread P19E, architecture §6/§9 Concurrency).
 *
 * A plain, JVM-only, zero-Android ownership primitive: one [Cancellation] per
 * request. When [cancel] is called (Stop pressed, model switched, screen closed)
 * it fires each registered [onDone] callback EXACTLY ONCE. The transport
 * registers a callback that aborts the live connection, so a Stop reaches the
 * socket — it does not merely flag a variable that nobody reads.
 *
 * The callbacks run on the thread that calls [cancel], so a token that is
 * created cancelled (an already-stopped session) delivers to late registrants
 * immediately — that is what makes the "response arrives after stop" case
 * stale-safe: a late transport registration aborts itself before returning.
 *
 * Deterministic and lock-free enough for the request path: [onDone] appends to
 * a [CopyOnWriteArrayList]; [cancel] is idempotent (a `fired` guard) so a
 * double-Stop cannot double-fire. No coroutines, no Android, no AI.
 */
class Cancellation {
    @Volatile
    var cancelled: Boolean = false
        private set

    private var fired = false
    private val done = CopyOnWriteArrayList<() -> Unit>()

    /** Idempotent: the first call fires the [onDone] callbacks; later calls no-op. */
    fun cancel() {
        val toFire: List<() -> Unit>
        synchronized(this) {
            if (fired) return
            fired = true
            cancelled = true
            toFire = done.toList()
            done.clear()
        }
        toFire.forEach { runCatching(it) }
    }

    /** Register a cleanup. Delivered immediately if the token is already cancelled. */
    fun onDone(action: () -> Unit) {
        synchronized(this) {
            if (fired) {
                runCatching(action)
                return
            }
            done.add(action)
        }
    }

    companion object {
        /** A token that is never cancelled (the default for a request with no Stop). */
        val NONE = Cancellation()
    }
}
