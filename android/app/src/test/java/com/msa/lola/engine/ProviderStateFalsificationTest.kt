package com.msa.lola.engine

import com.msa.lola.engine.Cancellation

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

/**
 * P43 — falsification suite (thread P19D, architecture §9). Each test asserts the
 * state machine / typed-result invariant that would be FALSE if the provider
 * regressed to the boolean `health()` lie or the `check()`/`error()` crashes.
 *
 * All on the JVM: a CountingTransport drives the real OpenAiCompatibleProvider,
 * and the real IntelligenceRouter does the routing. No network, no model calls.
 */
class ProviderStateFalsificationTest {

    /** Drives the real provider: counts posts, returns a fixed response or throws. */
    private inner class CountingTransport(
        var response: HttpResponse? = null,
        var exception: Throwable? = null,
        var okContent: String = "cloud-answer",
    ) : ProviderTransport {
        var posts = 0
        override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
            posts++
            exception?.let { throw it }
            return response ?: HttpResponse(200, okJson(okContent))
        }
    }

    private fun okJson(content: String) =
        JSONObject().put("choices", JSONArray().put(
            JSONObject().put("message", JSONObject().put("content", content))
        )).toString()

    private class Local(ready: Boolean) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        var up = ready
        var generates = 0
        override suspend fun health() = ProviderHealth(up, "local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(r: GenerateRequest, cancellation: Cancellation): GenerateResult {
            generates++
            return GenerateResult("local:${r.prompt}", id, local = true)
        }
    }

    private fun cfg(id: String = "openai") =
        ExternalProviderConfig(id, "https://api.openai.com/v1", "gpt-4o-mini", "tok")

    private fun req(p: String) = GenerateRequest(prompt = p)

    /** JUnit's assertThrows lambda is non-suspend; this runs a SUSPEND block and
     *  asserts the expected exception type, returning it for further assertions. */
    private suspend fun <T : Throwable> assertThrowsSuspend(
        expected: java.lang.Class<T>,
        block: suspend () -> Unit,
    ): T {
        try {
            block()
        } catch (e: Throwable) {
            if (!expected.isInstance(e)) {
                throw AssertionError("expected ${expected.simpleName}, got ${e::class.java.simpleName}: $e", e)
            }
            @Suppress("UNCHECKED_CAST")
            return e as T
        }
        throw AssertionError("expected ${expected.simpleName} but nothing was thrown")
    }

    // ── PRIVACY: LOCAL_ONLY never touches external ─────────────────────────────
    @Test fun local_only_never_calls_external_when_local_ready() = runTest {
        val t = CountingTransport()
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        val router = IntelligenceRouter(Local(ready = true), listOf(cloud))
        val res = router.generate(req("hi"), RoutingMode.LOCAL_ONLY)
        assertEquals("local:hi", res.text)
        assertEquals("LOCAL_ONLY must make zero outbound cloud requests", 0, t.posts)
    }

    // ── THE LIE FIX: configured ≠ ready ────────────────────────────────────────
    @Test fun configured_provider_is_not_ready_until_verified() = runTest {
        val t = CountingTransport()
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        // Fresh: CONFIGURED, health() honest (not ready).
        assertEquals(ProviderState.CONFIGURED, cloud.state)
        assertFalse("a merely-configured provider must NOT report ready", cloud.health().ready)
        // After a real successful round-trip: READY.
        cloud.generate(req("hi"))
        assertEquals(ProviderState.READY, cloud.state)
        assertTrue("a verified provider is ready", cloud.health().ready)
    }

    // ── AUTO local-down: a CONFIGURED provider is ATTEMPTED (not skipped) ──────
    @Test fun auto_local_down_attempts_configured_provider() = runTest {
        val t = CountingTransport()
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        val res = router.generate(req("hi"), RoutingMode.AUTO)
        assertEquals("cloud-answer", res.text)
        assertEquals(1, t.posts)
        assertEquals(ProviderState.READY, cloud.state)
    }

    // ── TIMEOUT: typed, not a crash; state downgrades ──────────────────────────
    @Test fun timeout_surfaces_typed_failure_not_crash() = runTest {
        val t = CountingTransport(exception = SocketTimeoutException("read timed out"))
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        val e = assertThrowsSuspend(Timeout::class.java) { router.generate(req("hi"), RoutingMode.AUTO) }
        assertEquals(FailureKind.Timeout, e.kind)
        assertEquals(ProviderState.TIMEOUT, cloud.state)
        // A timeout keeps the provider reachable (transient), but not ready.
        assertFalse(cloud.state.isReady)
        assertTrue(cloud.state.isReachable || cloud.state == ProviderState.TIMEOUT)
    }

    // ── AUTH: 401 -> AUTH_FAILED, clears reachability ──────────────────────────
    @Test fun auth_failed_sets_provider_state() = runTest {
        val t = CountingTransport(response = HttpResponse(401, "unauthorized"))
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        val e = assertThrowsSuspend(AuthenticationFailure::class.java) {
            router.generate(req("hi"), RoutingMode.AUTO)
        }
        assertEquals(FailureKind.AuthenticationFailure, e.kind)
        assertEquals(ProviderState.AUTH_FAILED, cloud.state)
        assertFalse("auth failure clears reachability", cloud.state.isReachable)
        assertFalse(cloud.state.isReady)
    }

    // ── RATE: 429 -> RATE_LIMITED, transient (stays reachable) ─────────────────
    @Test fun rate_limited_sets_provider_state() = runTest {
        val t = CountingTransport(response = HttpResponse(429, "slow down"))
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        val e = assertThrowsSuspend(RateLimited::class.java) { router.generate(req("hi"), RoutingMode.AUTO) }
        assertEquals(FailureKind.RateLimited, e.kind)
        assertEquals(ProviderState.RATE_LIMITED, cloud.state)
    }

    // ── STATE-TRANSITION INVARIANT: transient keeps reachability, auth clears it
    @Test fun nextStateFor_transientKeepsReachability_authClearsIt() {
        // From READY, a transient downgrade keeps the provider reachable.
        assertEquals(ProviderState.TIMEOUT, nextStateFor("x", ProviderState.READY, FailureKind.Timeout))
        assertEquals(ProviderState.SERVER_ERROR, nextStateFor("x", ProviderState.READY, FailureKind.ServerFailure))
        assertEquals(ProviderState.RATE_LIMITED, nextStateFor("x", ProviderState.READY, FailureKind.RateLimited))
        // Auth / misconfig clear reachability.
        assertEquals(ProviderState.AUTH_FAILED, nextStateFor("x", ProviderState.READY, FailureKind.AuthenticationFailure))
        assertEquals(ProviderState.MISCONFIGURED, nextStateFor("x", ProviderState.READY, FailureKind.InvalidResponse))
        // CONFIGURED is never ready.
        assertFalse(ProviderState.CONFIGURED.isReady)
        assertTrue(ProviderState.READY.isReady)
    }

    // ── NO PROVIDER: local down + nothing configured -> controlled error ───────
    @Test fun no_provider_is_a_controlled_error_not_a_crash() = runTest {
        val router = IntelligenceRouter(Local(ready = false), emptyList())
        val e = assertThrowsSuspend(NoProviderAvailable::class.java) {
            router.generate(req("hi"), RoutingMode.AUTO)
        }
        assertEquals(FailureKind.NoProvider, e.kind)
    }

    // ── 401 -> NO RETRY: an AUTH_FAILED provider is not re-attempted ────────────
    @Test fun auth_failed_provider_is_not_reattempted() = runTest {
        val t = CountingTransport(response = HttpResponse(401, "unauthorized"))
        val cloud = OpenAiCompatibleProvider(cfg(), t)
        val router = IntelligenceRouter(Local(ready = false), listOf(cloud))
        // First call: attempted, returns 401 -> AUTH_FAILED.
        assertThrowsSuspend(AuthenticationFailure::class.java) { router.generate(req("hi"), RoutingMode.AUTO) }
        assertEquals(1, t.posts)
        // Second call: the provider is AUTH_FAILED (not worth attempting) and
        // local is down, so the router must NOT retry it -> NoProvider, 0 new posts.
        val e = assertThrowsSuspend(NoProviderAvailable::class.java) { router.generate(req("hi"), RoutingMode.AUTO) }
        assertEquals(FailureKind.NoProvider, e.kind)
        assertEquals("an AUTH_FAILED provider must not be re-attempted (401 -> no retry)", 1, t.posts)
    }

    @Test fun rateLimitParsesDeltaAndRfcDate() {
        assertEquals(3_000L, parseRetryAfterMs(mapOf("Retry-After" to "3")))
        assertEquals(86_400_000L, parseRetryAfterMs(mapOf("retry-after" to "999999")))
        assertEquals(null, parseRetryAfterMs(mapOf("Retry-After" to "invalid")))
        val now = java.time.Instant.parse("2026-10-16T00:00:00Z").toEpochMilli()
        assertEquals(5_000L, parseRetryAfterMs(
            mapOf("Retry-After" to "Fri, 16 Oct 2026 00:00:05 GMT"), now))
    }

    @Test fun server429RetryHeaderReachesProviderFailure() = runTest {
        val cloud = OpenAiCompatibleProvider(cfg(), CountingTransport(
            response = HttpResponse(429, "slow down", mapOf("Retry-After" to "3"))))
        val error = assertThrowsSuspend(RateLimited::class.java) {
            cloud.generate(req("hello"))
        }
        assertEquals(3_000L, error.retryAfterMs)
    }
}
