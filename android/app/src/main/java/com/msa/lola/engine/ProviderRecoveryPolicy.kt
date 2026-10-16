package com.msa.lola.engine

/** A deterministic provider cooldown gate. It never initiates an implicit network retry. */
class ProviderRecoveryPolicy(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val transientBaseMs: Long = 2_000L,
    private val rateLimitMs: Long = 60_000L,
    private val maxTransientMs: Long = 60_000L,
) {
    init {
        require(transientBaseMs > 0 && rateLimitMs > 0 && maxTransientMs >= transientBaseMs)
    }

    private data class Entry(
        var transientFailures: Int = 0,
        var allowedAt: Long = 0,
        var configurationBlocked: Boolean = false,
    )
    private val entries = mutableMapOf<String, Entry>()

    @Synchronized fun canAttempt(providerId: String): Boolean {
        val e = entries[providerId] ?: return true
        return !e.configurationBlocked && nowMs() >= e.allowedAt
    }

    @Synchronized fun success(providerId: String) {
        entries.remove(providerId)
    }

    @Synchronized fun failure(providerId: String, kind: FailureKind, retryAfterMs: Long? = null) {
        val e = entries.getOrPut(providerId) { Entry() }
        when (kind) {
            FailureKind.AuthenticationFailure, FailureKind.InvalidResponse -> e.configurationBlocked = true
            FailureKind.RateLimited -> {
                val delay = retryAfterMs?.coerceIn(1_000L, 86_400_000L) ?: rateLimitMs
                e.allowedAt = laterOf(e.allowedAt, nowMs() + delay)
            }
            FailureKind.Timeout, FailureKind.NetworkUnavailable, FailureKind.ServerFailure -> {
                e.transientFailures = (e.transientFailures + 1).coerceAtMost(30)
                val shift = (e.transientFailures - 1).coerceAtMost(20)
                val delay = (transientBaseMs * (1L shl shift)).coerceAtMost(maxTransientMs)
                e.allowedAt = laterOf(e.allowedAt, nowMs() + delay)
            }
            FailureKind.Cancelled, FailureKind.NoProvider -> Unit
        }
    }

    /** Called after explicit provider reconfiguration; never on every request. */
    @Synchronized fun reset() = entries.clear()

    @Synchronized fun cooldownRemainingMs(providerId: String): Long {
        val e = entries[providerId] ?: return 0L
        if (e.configurationBlocked) return Long.MAX_VALUE
        return (e.allowedAt - nowMs()).coerceAtLeast(0L)
    }

    private fun laterOf(a: Long, b: Long) = if (a >= b) a else b
}
