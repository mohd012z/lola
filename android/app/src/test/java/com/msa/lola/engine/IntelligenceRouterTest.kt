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
    @Test fun hybridAdvisoryCancellationPropagates() = runTest {
        val cancelling = object : AIProvider {
            override val id = "cloud"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                throw Cancelled("user stopped")
            }
        }
        val router = IntelligenceRouter(FakeLocal(true), listOf(cancelling))
        assertThrows(Cancelled::class.java) {
            kotlinx.coroutines.runBlocking {
                router.generate(GenerateRequest("hello"), RoutingMode.HYBRID)
            }
        }
    }

    @Test fun hybridAdvisoryOrdinaryFailureStillDegradesToLocal() = runTest {
        val failing = object : AIProvider {
            override val id = "cloud"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                throw ServerFailure("temporary outage")
            }
        }
        val result = IntelligenceRouter(FakeLocal(true), listOf(failing))
            .generate(GenerateRequest("hello"), RoutingMode.HYBRID)
        assertEquals("SINGLE_SOURCE", result.evidenceState)
        assertTrue(result.needsRecheck)
    }

    @Test fun autoCoroutineCancellationDoesNotTryNextProvider() = runTest {
        var fallbackCalls = 0
        val cancelledProvider = object : AIProvider {
            override val id = "cancelled"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                throw java.util.concurrent.CancellationException("stop")
            }
        }
        val fallback = object : AIProvider {
            override val id = "fallback"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                fallbackCalls++
                return GenerateResult("should not execute", id, false)
            }
        }
        val router = IntelligenceRouter(FakeLocal(false), listOf(cancelledProvider, fallback))
        try {
            router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
            fail("AUTO must propagate cancellation without trying another provider")
        } catch (_: java.util.concurrent.CancellationException) {
            // Expected: cancellation is not a recoverable provider failure.
        }
        assertEquals(0, fallbackCalls)
    }

    @Test fun hybridCoroutineCancellationDoesNotReturnLocalSuccess() = runTest {
        val cancelledProvider = object : AIProvider {
            override val id = "cancelled"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                throw java.util.concurrent.CancellationException("stop")
            }
        }
        val router = IntelligenceRouter(FakeLocal(true), listOf(cancelledProvider))
        try {
            router.generate(GenerateRequest("hello"), RoutingMode.HYBRID)
            fail("HYBRID must not return a successful local response after cancellation")
        } catch (_: java.util.concurrent.CancellationException) {
            // Expected: cancellation must propagate.
        }
    }

}
