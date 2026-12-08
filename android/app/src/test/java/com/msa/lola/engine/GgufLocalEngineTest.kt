package com.msa.lola.engine

import com.msa.lola.resource.ResourceDecision
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class GgufLocalEngineTest {
    private class FakeNative : GgufNativeBridge {
        var loaded = false
        var config = GgufRuntimeConfig()
        var generatedBudget = 0
        override fun loadModel(path: String, config: GgufRuntimeConfig): Boolean {
            loaded = path.endsWith(".gguf")
            this.config = config
            return loaded
        }
        override fun generate(prompt: String, maxNewTokens: Int): String {
            check(loaded)
            generatedBudget = maxNewTokens
            return "local:$prompt"
        }
        override fun unload() { loaded = false }
    }

    @Test fun unavailableBeforeModelLoad() = runTest {
        val engine = GgufLocalEngine(FakeNative())
        assertFalse(engine.health().ready)
    }

    @Test fun loadsGgufAndGeneratesLocally() = runTest {
        val native = FakeNative()
        val engine = GgufLocalEngine(native)
        assertTrue(engine.loadModel("/models/qwen.gguf").ready)
        val result = engine.generate(GenerateRequest("hello"))
        assertEquals("local:hello", result.text)
        assertEquals("local-gguf", result.provider)
        assertTrue(result.local)
        assertEquals(128, native.generatedBudget)
    }

    @Test fun governorReloadsRuntimeWithReducedBudgets() = runTest {
        val native = FakeNative()
        val engine = GgufLocalEngine(native)
        assertTrue(engine.loadModel("/models/qwen.gguf").ready)
        val decision = ResourceDecision(true, 2, 1024, 64, false, false, listOf("THERMAL_LOAD_REDUCED"))
        assertTrue(engine.applyResourceDecision(decision).ready)
        assertEquals(2, native.config.threads)
        assertEquals(1024, native.config.contextTokens)
        engine.generate(GenerateRequest("hello"))
        assertEquals(64, native.generatedBudget)
    }

    @Test fun governorPauseUnloadsAndBlocksGeneration() = runTest {
        val native = FakeNative()
        val engine = GgufLocalEngine(native)
        assertTrue(engine.loadModel("/models/qwen.gguf").ready)
        val decision = ResourceDecision(false, 1, 512, 32, true, false, listOf("CRITICAL_THERMAL_PRESSURE"))
        assertFalse(engine.applyResourceDecision(decision).ready)
        assertFalse(native.loaded)
        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { engine.generate(GenerateRequest("must not run")) }
        }
    }

    @Test fun stopReachesBlockingNativeCallAndNextRequestWorks() = kotlinx.coroutines.runBlocking {
        val entered = java.util.concurrent.CountDownLatch(1)
        val cancelled = java.util.concurrent.CountDownLatch(1)
        val begins = java.util.concurrent.atomic.AtomicInteger()
        val ends = java.util.concurrent.atomic.AtomicInteger()
        val native = object : GgufNativeBridge {
            override fun loadModel(path: String, config: GgufRuntimeConfig) = true
            override fun unload() = Unit
            override fun beginGeneration(timeoutMs: Int) { begins.incrementAndGet() }
            override fun endGeneration() { ends.incrementAndGet() }
            override fun cancelGeneration() { cancelled.countDown() }
            override fun generate(prompt: String, maxNewTokens: Int): String {
                if (begins.get() == 1) {
                    entered.countDown()
                    check(cancelled.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "Native cancellation never arrived" }
                    throw IllegalStateException("native aborted")
                }
                return "next response"
            }
        }
        val engine = GgufLocalEngine(native)
        assertTrue(engine.loadModel("/models/model.gguf").ready)
        val token = Cancellation()
        val worker = Thread {
            check(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            token.cancel()
        }
        worker.start()
        try {
            val result = runCatching { engine.generate(GenerateRequest("test"), token) }
            assertTrue(result.exceptionOrNull() is Cancelled)
            assertEquals("next response", engine.generate(GenerateRequest("next")).text)
            assertEquals(2, ends.get())
        } finally {
            worker.join(6000)
        }
    }

    @Test fun rejectsNonGgufModel() = runTest {
        val engine = GgufLocalEngine(FakeNative())
        assertFalse(engine.loadModel("/models/model.bin").ready)
    }
}