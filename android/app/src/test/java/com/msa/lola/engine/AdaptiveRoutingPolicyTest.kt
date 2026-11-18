package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * P49 — adaptive fallback policy (freellmapi study, 2026-10-28): the AUTO
 * cloud-fallback loop must be ADAPTIVE, not a static iteration order:
 *
 *  - a provider that 429s accumulates a PENALTY (and a cooldown), so it is
 *    attempted LAST next time;
 *  - a provider's penalty DECAYS with time (a rate-limited free tier recovers);
 *  - a provider IN COOLDOWN is skipped by the router (not attempted);
 *  - a QuotaGuard (RPM/TPM/RPD/TPD windows) rejects BEFORE the network when
 *    the local window is exhausted (typed RateLimited, no socket);
 *  - success REDUCES the penalty;
 *  - the LOCAL-first privacy invariant is untouched (local ready → cloud not
 *    attempted; LOCAL_ONLY + local down → typed NoProviderAvailable).
 *
 * Adaptive state lives in IntelligenceRouter's process-lifetime registries
 * (the router is rebuilt per request by the controller), so tests reset them
 * in @Before.
 */
class AdaptiveRoutingPolicyTest {

    @Before fun setUp() {
        IntelligenceRouter.resetPenalties()
    }

    /** A cloud provider whose failure/success behavior is scripted. */
    private class ScriptedExternal(
        override val id: String,
        private val script: (Int) -> Result,
    ) : AIProvider {
        data class Result(val answer: String = "", val failure: ProviderFailure? = null)

        var attempts = 0
            private set
        override val isLocal = false
        override suspend fun health() = ProviderHealth(true, "scripted")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            val r = script(attempts++)
            r.failure?.let { throw it }
            return GenerateResult(r.answer, id, false)
        }
    }

    private class FakeLocal(private val ready: Boolean) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        override suspend fun health() = ProviderHealth(ready, "local")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation) =
            GenerateResult("local", id, true)
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() = Unit
    }

    // ---------------------------------------------------------------- penalty core

    @Test fun penaltyIncreasesOnRateLimitAndDecreasesOnSuccess() {
        val penalty = AdaptivePenalty()
        assertEquals(0, penalty.value)
        penalty.onRateLimited()
        assertEquals(AdaptivePenalty.PENALTY_RATE_LIMITED, penalty.value)
        penalty.onRateLimited()
        assertEquals(AdaptivePenalty.PENALTY_RATE_LIMITED * 2, penalty.value)
        penalty.onSuccess()
        assertEquals(
            AdaptivePenalty.PENALTY_RATE_LIMITED * 2 - AdaptivePenalty.PENALTY_SUCCESS,
            penalty.value,
        )
    }

    @Test fun penaltyIsCapped() {
        val penalty = AdaptivePenalty()
        repeat(1000) { penalty.onRateLimited() }
        assertEquals(AdaptivePenalty.PENALTY_CAP, penalty.value)
    }

    @Test fun penaltyDecaysOverTime() {
        val penalty = AdaptivePenalty()
        penalty.onRateLimited()
        penalty.onRateLimited()
        val before = penalty.value
        assertTrue(before > 0)
        // 300s of decay at the documented -1/60s step removes 5 points.
        val after = penalty.decay(300_000L, System.currentTimeMillis())
        assertEquals(before - 5, after)
        assertTrue("decay must reduce the penalty", after < before)
    }

    @Test fun cooldownEngagesOnRateLimitAndClearsAfterWindow() {
        val penalty = AdaptivePenalty()
        val now = System.currentTimeMillis()
        assertFalse(penalty.inCooldown(now))
        penalty.onRateLimited()
        assertTrue(penalty.inCooldown(now))
        assertTrue(penalty.inCooldown(now + 30_000L))
        assertFalse(penalty.inCooldown(now + AdaptivePenalty.COOLDOWN_MS + 1000L))
    }

    // ---------------------------------------------------------------- quota guard

    @Test fun quotaGuardAllowsWithinWindowThenRejects() {
        val guard = QuotaGuard(rpm = 2, tpm = 1_000_000, rpd = 1_000_000, tpd = 1_000_000_000L)
        val now = System.currentTimeMillis()
        assertTrue(guard.tryAcquire(100, now))
        assertTrue(guard.tryAcquire(100, now + 1000L))
        assertFalse(guard.tryAcquire(100, now + 2000L)) // third in the minute
    }

    @Test fun quotaGuardTpmWindowRejectsLargePrompt() {
        val guard = QuotaGuard(rpm = 100, tpm = 1_000, rpd = 1_000_000, tpd = 1_000_000_000L)
        val now = System.currentTimeMillis()
        assertTrue(guard.tryAcquire(600, now))
        assertFalse(guard.tryAcquire(600, now + 1000L)) // 600+600 > 1000 TPM
    }

    @Test fun quotaGuardWindowsExpire() {
        val guard = QuotaGuard(rpm = 1, tpm = 1_000_000, rpd = 1_000_000, tpd = 1_000_000_000L)
        val now = System.currentTimeMillis()
        assertTrue(guard.tryAcquire(10, now))
        assertFalse(guard.tryAcquire(10, now + 1000L))
        assertTrue(guard.tryAcquire(10, now + 61_000L)) // minute window slid
    }

    @Test fun quotaGuardEstimatesTokensAtFourCharsPerToken() {
        assertEquals(1, QuotaGuard.estimateTokens(""))
        assertEquals(1, QuotaGuard.estimateTokens("abc"))
        assertEquals(10, QuotaGuard.estimateTokens("x".repeat(40)))
        assertEquals(11, QuotaGuard.estimateTokens("x".repeat(41)))
    }

    // ---------------------------------------------------------------- router policy

    @Test fun routerOrdersCandidatesByPenalty() = runTest {
        val a = ScriptedExternal("a") { ScriptedExternal.Result(answer = "from-a") }
        val b = ScriptedExternal("b") { ScriptedExternal.Result(answer = "from-b") }
        val router = IntelligenceRouter(FakeLocal(false), listOf(a, b))
        // a had a 429 in a previous request (state persists across routers)
        IntelligenceRouter.penaltyFor("a").onRateLimited()
        val result = router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
        assertEquals("from-b", result.text)
        assertEquals("b", result.provider)
        assertEquals(0, a.attempts) // a was deprioritized (cooldown), not first
        assertEquals(1, b.attempts)
    }

    @Test fun routerSkipsProviderInCooldown() = runTest {
        val a = ScriptedExternal("a") { ScriptedExternal.Result(answer = "from-a") }
        val b = ScriptedExternal("b") { ScriptedExternal.Result(answer = "from-b") }
        val router = IntelligenceRouter(FakeLocal(false), listOf(a, b))
        IntelligenceRouter.penaltyFor("a").onRateLimited() // a in cooldown now
        val result = router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
        assertEquals("from-b", result.text)
        assertEquals(0, a.attempts) // a NOT attempted while in cooldown
        assertEquals(1, b.attempts)
    }

    @Test fun routerRecordsRateLimitDuringFailover() = runTest {
        // a always 429s, b always answers. After the first request a's penalty
        // must be recorded so the NEXT request deprioritizes a (adaptation
        // across requests).
        val a = ScriptedExternal("a") { ScriptedExternal.Result(failure = RateLimited("429 scripted")) }
        val b = ScriptedExternal("b") { ScriptedExternal.Result(answer = "from-b") }
        val router = IntelligenceRouter(FakeLocal(false), listOf(a, b))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
        assertEquals("from-b", result.text)
        assertEquals(1, a.attempts)
        assertTrue(
            IntelligenceRouter.penaltyFor("a").value >= AdaptivePenalty.PENALTY_RATE_LIMITED,
        )
        // second request: a is in cooldown now -> b is attempted first, and a
        // is skipped entirely (0 additional attempts).
        val second = IntelligenceRouter(FakeLocal(false), listOf(a, b)).generate(
            GenerateRequest("again"), RoutingMode.AUTO,
        )
        assertEquals("from-b", second.text)
        assertEquals(1, a.attempts) // unchanged — cooldown skip
        assertEquals(2, b.attempts)
    }

    @Test fun routerAllProvidersDownStillThrowsTyped() = runTest {
        val a = ScriptedExternal("a") { ScriptedExternal.Result(failure = RateLimited("429")) }
        val router = IntelligenceRouter(FakeLocal(false), listOf(a))
        try {
            router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
            fail("expected a typed ProviderFailure")
        } catch (e: ProviderFailure) {
            assertTrue(e is NoProviderAvailable || e is RateLimited)
        }
    }

    @Test fun routerLocalFirstInvariantHolds() = runTest {
        // LOCAL-first: when local is ready the router NEVER touches cloud,
        // even with a clean fallback chain (privacy invariant preserved).
        val a = ScriptedExternal("a") { ScriptedExternal.Result(answer = "from-a") }
        val router = IntelligenceRouter(FakeLocal(true), listOf(a))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.LOCAL_ONLY)
        assertEquals("local", result.provider)
        assertEquals(0, a.attempts)
    }

    @Test fun routerQuotaGuardRejectsBeforeNetwork() = runTest {
        // A provider whose local window is exhausted must be rejected WITHOUT
        // a socket: the scripted transport counts attempts; 0 means no network.
        val a = ScriptedExternal("a") { ScriptedExternal.Result(answer = "from-a") }
        val router = IntelligenceRouter(FakeLocal(false), listOf(a))
        val guard = QuotaGuard(rpm = 1, tpm = 1_000_000, rpd = 1_000_000, tpd = 1_000_000_000L)
        IntelligenceRouter.noteQuota("a", guard)
        val now = System.currentTimeMillis()
        assertTrue(guard.tryAcquire(100, now)) // pre-exhaust the minute window
        try {
            router.generate(GenerateRequest("hello " + "x".repeat(200)), RoutingMode.AUTO)
            fail("expected a typed ProviderFailure (quota rejected pre-network)")
        } catch (e: ProviderFailure) {
            assertTrue("quota pacing must surface as RateLimited, was $e", e is RateLimited)
        }
        assertEquals("no socket opened when the quota window is exhausted", 0, a.attempts)
    }
}
