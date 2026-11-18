package com.msa.lola.engine

/**
 * P49 — local 4-window quota guard (freellmapi study 2026-10-28).
 *
 * The free tiers (Groq 14k TPM, Cerebras, Mistral La Plateforme, OpenRouter
 * `:free`, Cloudflare Workers AI) have aggressive RATE LIMITS. The guard paces
 * OUR OWN requests BEFORE they hit the socket: four sliding windows per
 * provider — requests/tokens × minute/day. When a window is exhausted the
 * [tryAcquire] fails and the provider throws a typed [RateLimited] WITHOUT a
 * network call (no wasted 429, no socket, no cooldown blow-up from our own
 * pacing).
 *
 * Windows are in-memory per process (they reset on app restart — acceptable:
 * the server-side 429 is the second line of defense). Token counts are the
 * same ~4-chars-per-token estimate the freellmapi router uses; it paces, it
 * does not bill.
 *
 * Token windows store (timestamp, tokens) PAIRS — never bare counts. Pruning
 * compares the entry's timestamp against the window; a bare count compared as
 * a timestamp would self-prune (a 600-token entry looks "older than a minute"
 * next to now=1.7e12) and the TPM window would never accumulate.
 */
class QuotaGuard(
    val rpm: Int = DEFAULT_RPM,
    val tpm: Int = DEFAULT_TPM,
    val rpd: Int = DEFAULT_RPD,
    val tpd: Long = DEFAULT_TPD,
) {
    companion object {
        const val DEFAULT_RPM = 30
        const val DEFAULT_TPM = 200_000
        const val DEFAULT_RPD = 2_000
        const val DEFAULT_TPD = 5_000_000L
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 86_400_000L
        const val CHARS_PER_TOKEN = 4

        /** ~4 chars/token, minimum 1. Same estimate as the freellmapi router. */
        fun estimateTokens(text: String): Int =
            if (text.isEmpty()) 1 else (text.length + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

        /** Default guard for a freshly configured provider (conservative). */
        fun defaults(): QuotaGuard = QuotaGuard()
    }

    private data class TokEntry(val ts: Long, val tokens: Long)

    private val reqMinute = ArrayDeque<Long>()
    private val tokMinute = ArrayDeque<TokEntry>()
    private val reqDay = ArrayDeque<Long>()
    private val tokDay = ArrayDeque<TokEntry>()

    /**
     * Consume [estimatedTokens] of budget now. Returns true and records the
     * usage when ALL four windows have room; false (and records nothing) when
     * any window would be exceeded.
     */
    fun tryAcquire(estimatedTokens: Int, now: Long = System.currentTimeMillis()): Boolean {
        synchronized(this) {
            prune(now)
            if (reqMinute.size >= rpm) return false
            if (windowTokens(tokMinute) + estimatedTokens.toLong() > tpm.toLong()) return false
            if (reqDay.size >= rpd) return false
            if (windowTokens(tokDay) + estimatedTokens.toLong() > tpd) return false
            val t = estimatedTokens.toLong()
            reqMinute.addLast(now)
            tokMinute.addLast(TokEntry(now, t))
            reqDay.addLast(now)
            tokDay.addLast(TokEntry(now, t))
            return true
        }
    }

    /** Explicit Long accumulation — no `.sumOf`/`.sum` overload ambiguity under K2. */
    private fun windowTokens(entries: ArrayDeque<TokEntry>): Long {
        var total = 0L
        for (e in entries) total += e.tokens
        return total
    }

    private fun prune(now: Long) {
        while (reqMinute.isNotEmpty() && now - reqMinute.first() >= MINUTE_MS) reqMinute.removeFirst()
        while (tokMinute.isNotEmpty() && now - tokMinute.first().ts >= MINUTE_MS) tokMinute.removeFirst()
        while (reqDay.isNotEmpty() && now - reqDay.first() >= DAY_MS) reqDay.removeFirst()
        while (tokDay.isNotEmpty() && now - tokDay.first().ts >= DAY_MS) tokDay.removeFirst()
    }
}
