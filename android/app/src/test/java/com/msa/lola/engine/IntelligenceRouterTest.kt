package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class IntelligenceRouterTest {
    private class FakeLocal(private val ready: Boolean) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        override suspend fun health() = ProviderHealth(ready, if (ready) "ready" else "offline")
        override suspend fun generate(request: GenerateRequest) = GenerateResult("local", id, true)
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
        override suspend fun generate(request: GenerateRequest) = GenerateResult(answer, id, false)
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
        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { router.generate(GenerateRequest("hello"), RoutingMode.LOCAL_ONLY) }
        }
    }

    @Test fun autoPrefersHealthyLocal() = runTest {
        val router = IntelligenceRouter(FakeLocal(true), listOf(FakeExternal("cloud", true, "remote")))
        val result = router.generate(GenerateRequest("hello"), RoutingMode.AUTO)
        assertEquals("local", result.provider)
        assertTrue(result.local)
    }
}
