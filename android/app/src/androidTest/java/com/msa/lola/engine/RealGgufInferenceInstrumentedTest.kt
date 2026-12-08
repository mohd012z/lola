package com.msa.lola.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * P48 (thread P19H): the real-runtime proof boundary — a REAL GGUF model is
 * loaded through the JNI and used to generate text offline on a device.
 *
 * P48 skips only when no explicit model argument is provided: the connectedCheck CI job runs WITHOUT the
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
    fun loadsRealModelAndGeneratesOfflineText() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val modelPath = args.getString("lolaModelPath")
        assumeTrue("Explicit real-model run requires lolaModelPath", !modelPath.isNullOrBlank())
        requireNotNull(modelPath)
        val model = File(modelPath)
        assertTrue("GGUF model missing: $modelPath", model.isFile)

        val engine = GgufLocalEngine()
        val health = engine.loadModel(
            model.absolutePath,
            GgufRuntimeConfig(threads = 2, contextTokens = 512, maxNewTokens = 24)
        )
        assertTrue("Real GGUF load failed: ${health.detail}", health.ready)

        try {
            val started = android.os.SystemClock.elapsedRealtime()
            val result = engine.generate(GenerateRequest(prompt = "Reply with the single word LOLA."))
            assertTrue("JNI returned empty generated text", result.text.isNotBlank())
            assertTrue("Expected local provider", result.local)
            assertTrue("Expected local-gguf provider", result.provider == "local-gguf")
            android.util.Log.i("LOLA-QA", "Real GGUF response elapsedMs=" + (android.os.SystemClock.elapsedRealtime() - started))

            // Verify an actual JNI request is active before cancelling it. Use
            // a bounded longer prefill to make the running phase observable.
            val token = Cancellation()
            val worker = async(Dispatchers.Default) {
                runCatching { engine.generate(GenerateRequest("Read this text: " + "local model inference ".repeat(90) + " Summarize it."), token) }
            }
            try {
                withTimeout(20_000) {
                    while (engine.preview().stage == 0 && !worker.isCompleted) delay(2)
                }
                assertTrue("Expected native inference to be running before Stop", !worker.isCompleted)
                token.cancel()
                val stopped = withTimeout(20_000) { worker.await() }
                assertTrue("Stop must reach real JNI and report Cancelled", stopped.exceptionOrNull() is Cancelled)
            } finally { token.cancel() }
            val recovered = engine.generate(GenerateRequest("Say hello."))
            assertTrue("Next native request must recover after Stop", recovered.text.isNotBlank())
        } finally {
            engine.unload()
        }
    }
}
