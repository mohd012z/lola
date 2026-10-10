package com.msa.lola.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * P48 (thread P19H): the real-runtime proof boundary — a REAL GGUF model is
 * loaded through the JNI and used to generate text offline on a device.
 *
 * P48 @Ignore's this by default: the connectedCheck CI job runs WITHOUT the
 * lolaModelPath argument (no model is provisioned there), and a missing
 * required argument used to hard-fail the suite. Run it explicitly on a
 * device/emulator with the argument:
 *   adb shell am instrument-arg lolaModelPath /path/to/model.gguf
 * or via gradle: connectedCheck -PlolaModelPath=... (forwarded through the
 * instrumentation args of the calling job).
 */
@RunWith(AndroidJUnit4::class)
class RealGgufInferenceInstrumentedTest {
    @Test
    @Ignore("P48: requires the lolaModelPath instrumentation argument; CI runs the P19H adversarial suite without a model — run explicitly on-device when a GGUF fixture is available")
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
        assertTrue("Real GGUF load failed: ${health.detail}", health.ready)

        val result = engine.generate(
            GenerateRequest(prompt = "Reply with the single word LOLA.")
        )
        assertTrue("JNI returned empty generated text", result.text.isNotBlank())
        assertTrue("Expected local provider", result.local)
        assertTrue("Expected local-gguf provider", result.provider == "local-gguf")
        engine.unload()
    }
}
