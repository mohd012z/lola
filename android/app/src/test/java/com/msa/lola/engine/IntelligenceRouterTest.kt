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

    // CLOUD mode (ChatGPT-API slice): explicit cloud-first with an honest
    // local fallback — local is ready or not, CLOUD tries cloud first.
    @Test fun cloudAnswersFromCloudEvenWhenLocalIsReady() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", true, "remote")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.CLOUD)
        assertEquals("remote", result.text)
        assertEquals("cloud", result.provider)
        assertFalse(result.local)
    }

    @Test fun cloudFallsBackToHealthyLocalWithHonestMarker() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", false, "unused")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.CLOUD)
        assertEquals("local", result.provider)
        assertTrue(result.local)
        assertTrue(result.needsRecheck)
        assertTrue("fallback must be marked, never silent", result.text.contains("answered on-device"))
    }

    @Test fun cloudWithBothDownThrowsTypedNoProvider() = runTest {
        val router = IntelligenceRouter(FakeLocal(false), listOf(FakeExternal("cloud", false, "unused")))
        assertThrows(ProviderFailure::class.java) {
            kotlinx.coroutines.runBlocking { router.generate(GenerateRequest("hello"), RoutingMode.CLOUD) }
        }
    }

    @Test fun cloudWithNothingConfiguredThrowsHonestError() = runTest {
        val router = IntelligenceRouter(FakeLocal(true))
        assertThrows(NoProviderAvailable::class.java) {
            kotlinx.coroutines.runBlocking { router.generate(GenerateRequest("hello"), RoutingMode.CLOUD) }
        }
    }

    @Test fun cloudTriesProvidersInGivenOrder() = runTest {
        // Registration order IS the priority order (the injector sorts by
        // priority): first is down, second answers — the loop must skip the
        // failed first and not reorder by id or health.
        val router = IntelligenceRouter(
            FakeLocal(true),
            listOf(FakeExternal("first", false, "unused"), FakeExternal("second", true, "second-answ"))
        )
        val result = router.generate(GenerateRequest("hello"), RoutingMode.CLOUD)
        assertEquals("second-answ", result.text)
        assertEquals("second", result.provider)
    }
}