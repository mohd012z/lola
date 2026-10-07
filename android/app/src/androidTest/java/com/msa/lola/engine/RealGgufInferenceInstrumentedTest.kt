package com.msa.lola.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RealGgufInferenceInstrumentedTest {
    @Test
    fun loadsRealModelAndGeneratesOfflineText() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val modelPath = args.getString("lolaModelPath")
            ?: error("lolaModelPath instrumentation argument is required")
        val model = File(modelPath)
        assertTrue("GGUF model missing: $modelPath", model.isFile)

        val engine = GgufLocalEngine()
        val health = engine.loadModel(
            model.absolutePath,
            GgufRuntimeConfig(threads = 2, contextTokens = 512, maxNewTokens = 24)
        )
        assertTrue("Real GGUF load failed: ${health.detail}", health.healthy)

        val result = engine.generate(
            GenerateRequest(prompt = "Reply with the single word LOLA.")
        )
        assertTrue("JNI returned empty generated text", result.text.isNotBlank())
        assertTrue("Expected local provider", result.local)
        assertTrue("Expected local-gguf provider", result.provider == "local-gguf")
        engine.unload()
    }
}
