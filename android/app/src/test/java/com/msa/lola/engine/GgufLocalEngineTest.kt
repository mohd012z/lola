package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class GgufLocalEngineTest {
    private class FakeNative : GgufNativeBridge {
        var loaded = false
        override fun loadModel(path: String): Boolean { loaded = path.endsWith(".gguf"); return loaded }
        override fun generate(prompt: String): String {
            check(loaded)
            return "local:$prompt"
        }
        override fun unload() { loaded = false }
    }

    @Test fun unavailableBeforeModelLoad() = runTest {
        val engine = GgufLocalEngine(FakeNative())
        assertFalse(engine.health().ready)
    }

    @Test fun loadsGgufAndGeneratesLocally() = runTest {
        val engine = GgufLocalEngine(FakeNative())
        assertTrue(engine.loadModel("/models/qwen.gguf").ready)
        val result = engine.generate(GenerateRequest("hello"))
        assertEquals("local:hello", result.text)
        assertEquals("local-gguf", result.provider)
        assertTrue(result.local)
    }

    @Test fun rejectsNonGgufModel() = runTest {
        val engine = GgufLocalEngine(FakeNative())
        assertFalse(engine.loadModel("/models/model.bin").ready)
    }
}
