package com.msa.lola.engine

/**
 * P49 — adaptive fallback penalty (freellmapi study 2026-10-28, Path B→M2).
 *
 * A provider that rate-limits (HTTP 429) accumulates a PENALTY and enters a
 * COOLDOWN, so the [IntelligenceRouter] deprioritizes it (sorted last) and
 * skips it while the cooldown is live. Transient failures (5xx / timeout /
 * no-network) add a SMALLER penalty with no cooldown. Success erodes the
 * penalty. The penalty DECAYS with time — a free tier's rate limit is not a
 * permanent demotion, and the router must re-earn trust for a previously
 * failing provider by actually trying (and succeeding) it.
 *
 * This is the on-device port of the freellmapi router's `priority + penalty`
 * ordering (yawo/freellmapi-proxy server-rs router.rs; tashfeenahmed/freellmapi
 * bandit+cooldown engine). Deterministic and lock-free for a single inference
 * session; the methods are synchronized so a parallel health probe can never
 * observe a torn state.
 */
class AdaptivePenalty {
    companion object {
        const val PENALTY_RATE_LIMITED = 10
        const val PENALTY_TRANSIENT = 3
        const val PENALTY_SUCCESS = 1
        const val PENALTY_CAP = 100
        const val COOLDOWN_MS = 90_000L
        const val DECAY_STEP_MS = 60_000L
    }

    @Volatile
    private var penalty: Int = 0

    @Volatile
    private var cooldownUntil: Long = 0L

    @Volatile
    private var lastDecayAt: Long = 0L

    /** Current demotion weight (0 = clean). The router sorts by this. */
    val value: Int
        get() = decayIfNeeded(System.currentTimeMillis())

    /** A provider in cooldown is SKIPPED (not attempted) this round. */
    fun inCooldown(now: Long = System.currentTimeMillis()): Boolean {
        decayIfNeeded(now)
        return cooldownUntil > now
    }

    fun onRateLimited(now: Long = System.currentTimeMillis()) {
        synchronized(this) {
            penalty = (penalty + PENALTY_RATE_LIMITED).coerceAtMost(PENALTY_CAP)
            cooldownUntil = now + COOLDOWN_MS
        }
    }

    fun onTransient(now: Long = System.currentTimeMillis()) {
        synchronized(this) {
            penalty = (penalty + PENALTY_TRANSIENT).coerceAtMost(PENALTY_CAP)
        }
    }

    fun onSuccess() {
        synchronized(this) {
            penalty = (penalty - PENALTY_SUCCESS).coerceAtLeast(0)
        }
    }

    /**
     * Time decay: for each full [DECAY_STEP_MS] elapsed since the last decay,
     * the penalty drops by one (cooldown is NOT extended by decay — it is an
     * absolute timestamp). Returns the (possibly reduced) penalty.
     */
    fun decay(elapsedMs: Long, now: Long): Int {
        synchronized(this) {
            if (penalty <= 0) {
                lastDecayAt = now
                return 0
            }
            val steps = (elapsedMs / DECAY_STEP_MS).toInt().coerceAtLeast(0)
            penalty = (penalty - steps).coerceAtLeast(0)
            lastDecayAt = now
            return penalty
        }
    }

    private fun decayIfNeeded(now: Long): Int {
        val last = lastDecayAt
        if (last == 0L) {
            synchronized(this) { if (lastDecayAt == 0L) lastDecayAt = now }
            return penalty
        }
        val elapsed = now - last
        if (elapsed >= DECAY_STEP_MS && penalty > 0) {
            synchronized(this) {
                // re-check under the lock; a concurrent decay already applied
                val cur = now - lastDecayAt
                if (cur >= DECAY_STEP_MS && penalty > 0) {
                    val steps = (cur / DECAY_STEP_MS).toInt()
                    penalty = (penalty - steps).coerceAtLeast(0)
                    lastDecayAt = now
                }
            }
        }
        return penalty
    }
}
