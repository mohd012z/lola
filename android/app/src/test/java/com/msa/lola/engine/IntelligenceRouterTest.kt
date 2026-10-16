package com.msa.lola.engine

import com.msa.lola.engine.Cancellation

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class IntelligenceRouterTest {
    private class FakeLocal(private val ready: Boolean) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        override suspend fun health() = ProviderHealth(ready, if (ready) "ready" else "offline")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation) = GenerateResult("local", id, true)
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() = Unit
    }

    private class FakeExternal(
        override val id: String,
        private val ready: Boolean,
        private val answer: String,
    ) : AIProvider {
        override val isLocal = false
        override suspend fun health() = ProviderHealth(ready, if (ready) "ready" else "down")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            // A non-ready provider fails on attempt (mirrors a real down provider).
            if (!ready) throw IllegalStateException("down")
            return GenerateResult(answer, id, false)
        }
    }

    @Test fun autoFallsBackToFirstHealthyExternalWhenLocalUnavailable() = runTest {
        val router = IntelligenceRouter(
            FakeLocal(false),
            listOf(FakeExternal("down", false, "x"), FakeExternal("cloud", true, "remote"))
        )
        val result = router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
        assertEquals("remote", result.text)
        assertEquals("cloud", result.provider)
        assertFalse(result.local)
    }

    @Test fun localOnlyFailsClosedWhenLocalUnavailable() = runTest {
        val router = IntelligenceRouter(FakeLocal(false), listOf(FakeExternal("cloud", true, "remote")))
        // P43: LOCAL_ONLY with local down is a controlled typed error (never a
        // silent cloud fallback).
        assertThrows(NoProviderAvailable::class.java) {
            kotlinx.coroutines.runBlocking { router.generate(GenerateRequest("hello"), RoutingMode.LOCAL_ONLY) }
        }
    }

    @Test fun autoPrefersHealthyLocal() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", true, "remote")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
        assertEquals("local", result.provider)
        assertTrue(result.local)
    }

    @Test fun hybridAgreementReturnsOneAnswerWithDualProvenance() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", true, "local")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.HYBRID)
        assertEquals("local", result.text)
        assertEquals("AGREEMENT", result.evidenceState)
        assertEquals(listOf("local", "cloud"), result.provenance)
        assertFalse(result.needsRecheck)
    }

    @Test fun hybridContradictionIsExplicitAndQuarantinedForRecheck() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", true, "different")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.HYBRID)
        assertEquals("CONTRADICTION", result.evidenceState)
        assertTrue(result.needsRecheck)
        assertTrue(result.text.contains("conflicting provider outputs"))
        assertTrue(result.text.contains("Local (local): local"))
        assertTrue(result.text.contains("External (cloud): different"))
    }

    @Test fun hybridWithoutHealthyExternalReturnsSingleSource() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", false, "unused")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.HYBRID)
        assertEquals("SINGLE_SOURCE", result.evidenceState)
        assertEquals(listOf("local"), result.provenance)
        assertTrue(result.needsRecheck)
    }

    @Test fun hybridAdvisoryCancelDoesNotMasqueradeAsSingleSource() = runTest {
        val cancelled = object : AIProvider {
            override val id = "cloud"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                throw Cancelled("stop")
            }
        }
        val router = IntelligenceRouter(FakeLocal(true), listOf(cancelled))
        assertThrows(Cancelled::class.java) {
            kotlinx.coroutines.runBlocking { router.generate(GenerateRequest("hello"), RoutingMode.HYBRID) }
        }
    }

    @Test fun autoSkipsCoolingProviderOnNextRequest() = runTest {
        var now = 0L
        val recovery = ProviderRecoveryPolicy(nowMs = { now })
        var calls = 0
        val throttled = object : AIProvider {
            override val id = "throttled"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(false, "not ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                calls++
                throw RateLimited("429")
            }
        }
        val available = FakeExternal("available", true, "ok")
        val router = IntelligenceRouter(FakeLocal(false), listOf(throttled, available), recovery = recovery)
        assertEquals("ok", router.generate(GenerateRequest("first"), RoutingMode.AUTO).text)
        assertEquals("ok", router.generate(GenerateRequest("second"), RoutingMode.AUTO).text)
        assertEquals(1, calls)
        now = 61_000L
        assertEquals("ok", router.generate(GenerateRequest("third"), RoutingMode.AUTO).text)
        assertEquals(2, calls)
    }
}
