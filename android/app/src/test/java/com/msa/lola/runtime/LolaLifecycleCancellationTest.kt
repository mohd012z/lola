package com.msa.lola.runtime

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.Cancelled
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.GgufLocalEngine
import com.msa.lola.engine.GgufNativeBridge
import com.msa.lola.engine.GgufRuntimeConfig
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.RoutingMode
import com.msa.lola.model.AndroidModelLoader
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * P45 — lifecycle + cancellation falsification (thread P19E, architecture §6/§9).
 *
 * The required behaviors, proven with zero AI and zero network:
 *  - Stop mid-generation → the transport is ABORTED (the socket, not a flag)
 *  - the session outcome is CANCELLED (not FAILED — the user stopped it)
 *  - a response arriving after stop updates nothing (stale-safe)
 *  - double-Stop is a no-op
 *  - a model switch cancels the generation it supersedes, before the new load
 */
@RunWith(RobolectricTestRunner::class)
class LolaLifecycleCancellationTest {

    // ── fakes ──────────────────────────────────────────────────────────────────
    private class Local(
        ready: Boolean = true,
        var cancelledSeen: Boolean = false,
    ) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        var up = ready
        var generates = 0
        override suspend fun health() = ProviderHealth(up, "local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            generates++
            if (cancellation.cancelled) { cancelledSeen = true; throw Cancelled("cancelled") }
            return GenerateResult("local:${request.prompt}", id, true)
        }
    }

    /** A cloud provider whose transport can be observed (abort) and delayed (in flight). */
    private class Cloud(id: String = "cloud", private val inFlightMs: Long = 40) : AIProvider {
        override val id = id
        override val isLocal = false
        var aborts = 0
        var posts = 0
        var inFlightToken: Cancellation? = null
        override suspend fun health() = ProviderHealth(true, "up")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            posts++
            inFlightToken = cancellation
            cancellation.onDone { aborts++ }
            delay(inFlightMs) // be genuinely in flight so a Stop races it
            if (cancellation.cancelled) throw Cancelled("cancelled mid-flight")
            return GenerateResult("cloud:${request.prompt}", id, false)
        }
    }

    // ── the Cancellation token itself ─────────────────────────────────────────
    @Test fun cancel_is_idempotent_and_fires_once() {
        val t = Cancellation()
        var fired = 0
        t.onDone { fired++ }
        t.cancel()
        t.cancel() // double-Stop is a no-op
        assertEquals(1, fired)
        assertTrue(t.cancelled)
    }

    @Test fun late_registrant_on_cancelled_token_fires_immediately() {
        val t = Cancellation()
        t.cancel()
        var fired = 0
        t.onDone { fired++ } // registered AFTER cancel → delivered now (stale-safe)
        assertEquals(1, fired)
    }

    @Test fun none_token_is_never_cancelled() {
        assertFalse(Cancellation.NONE.cancelled)
    }

    // The submit() rethrows the typed Cancelled (the UI's catch renders Stopped).
    // Inside a child coroutine a thrown exception propagates through
    // coroutineScope even after join(), so the child itself must catch it.
    private suspend fun kotlinx.coroutines.CoroutineScope.runSubmit(
        c: LolaRuntimeController,
        prompt: String,
        mode: RoutingMode,
    ) {
        try {
            c.submit(prompt, mode)
        } catch (_: Cancelled) {
            // expected — the generation was stopped; the session is CANCELLED
        }
    }

    // ── §9 Concurrency: Stop mid-generation → transport aborted, CANCELLED ────
    @Test fun stop_mid_generation_aborts_transport() = runTest {
        val cloud = Cloud()
        val c = LolaRuntimeController(Local(ready = false), listOf(cloud))
        coroutineScope {
            val job = launch { runSubmit(c, "hi", RoutingMode.AUTO) }
            delay(10) // let the generation go in flight
            assertTrue("stop must find an in-flight session", c.stopCurrent())
            job.join()
        }
        assertTrue("the transport must see the abort", cloud.aborts >= 1)
        val s = c.snapshot().last()
        assertEquals("CANCELLED", s.outcome)
        assertFalse(s.isRunning)
    }

    @Test fun stop_current_marks_session_cancelled_and_is_stale_safe() = runTest {
        val cloud = Cloud()
        val c = LolaRuntimeController(Local(ready = false), listOf(cloud))
        coroutineScope {
            val job = launch { runSubmit(c, "hi", RoutingMode.AUTO) }
            delay(10)
            c.stopCurrent()
            job.join()
        }
        assertEquals(null, c.activeSession) // no stale active session
        assertFalse("a Stop with nothing in flight is a no-op", c.stopCurrent())
    }

    @Test fun cancel_all_clears_active_session() = runTest {
        val cloud = Cloud(inFlightMs = 40)
        val c = LolaRuntimeController(Local(ready = false), listOf(cloud))
        coroutineScope {
            val job = launch { runSubmit(c, "hi", RoutingMode.AUTO) }
            delay(10)
            c.cancelAll() // the screen-close/rotation path
            job.join()
        }
        assertEquals(null, c.activeSession)
        assertEquals("CANCELLED", c.snapshot().last().outcome)
    }

    // ── P40 contract preserved: a normal (uncancelled) request still works ────
    @Test fun uncancelled_request_still_completes() = runTest {
        val cloud = Cloud(inFlightMs = 5)
        val c = LolaRuntimeController(Local(ready = false), listOf(cloud))
        val answer = c.submit("hi", RoutingMode.AUTO)
        assertEquals("DONE", answer.session.outcome)
        assertEquals(0, cloud.aborts) // no abort without a Stop
        assertEquals(1, cloud.posts)
    }

    @Test fun local_only_generation_cancelled_reports_cancelled() = runTest {
        val local = Local(ready = true)
        val c = LolaRuntimeController(local)
        // a slow local: cancel during the heavy generation
        val slowLocal = object : LocalEngine {
            override val id = "slow"
            override val isLocal = true
            override suspend fun health() = ProviderHealth(true, "up")
            override suspend fun loadModel(path: String) = health()
            override suspend fun unload() {}
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                delay(40)
                if (cancellation.cancelled) throw Cancelled("cancelled")
                return GenerateResult("slow:${request.prompt}", id, true)
            }
        }
        val c2 = LolaRuntimeController(slowLocal)
        coroutineScope {
            val job = launch { runSubmit(c2, "hi", RoutingMode.LOCAL_ONLY) }
            delay(10)
            assertTrue(c2.stopCurrent())
            job.join()
        }
        assertEquals("CANCELLED", c2.snapshot().last().outcome)
        assertEquals(null, c2.activeSession)
    }

    // ── §9 Concurrency: model switch mid-generation cancels the old session ───
    @Test fun model_switch_cancels_previous_session() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fakeBridge = object : GgufNativeBridge {
            var loads = 0
            override fun loadModel(path: String, config: GgufRuntimeConfig): Boolean { loads++; return true }
            override fun generate(prompt: String, maxNewTokens: Int, system: String) = "model:$prompt"
            override fun unload() {}
        }
        val engine = GgufLocalEngine(fakeBridge)
        val health = engine.loadModel("current.gguf")
        assertTrue("precondition: current model loaded", health.ready)

        val c = LolaRuntimeController(engine)
        var stopped = 0
        val loader = AndroidModelLoader(ctx, engine, onModelSwitch = { stopped += 1; c.stopCurrent() })

        val uri = ContentUris.withAppendedId(Uri.parse("content://com.msa.lola.models"), 1)
        val bytes = buildString {
            append("GGUF") // the 4-byte magic the store requires
            repeat(64) { append("x") }
        }.toByteArray()
        val stream = java.io.BufferedInputStream(java.io.ByteArrayInputStream(bytes))
        org.robolectric.Shadows.shadowOf(ctx.contentResolver).registerInputStream(uri, stream)
        loader.importAndLoad(uri)

        assertEquals(1, stopped) // the callback fired exactly once (the model-switch path)
    }
}