package com.msa.lola.runtime

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.msa.lola.cee.CeeEngine
import com.msa.lola.cee.CognitiveStore
import com.msa.lola.cee.Relation
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.Cancelled
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.RoutingMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * P48 (thread P19H) — the in-process adversarial tests that run in connectedCheck
 * on the CI emulator (no model, no network): the concurrency + privacy invariants
 * of the runtime controller under real device timing.
 *
 *  - double-send / rapid-fire against a slow local engine is SERIALIZED by the
 *    heavyweight admission (exactly one local generation in flight, the rest
 *    REJECTED — no crash, no stale session)
 *  - stop mid-generation marks CANCELLED (P45, verified on-device)
 *  - the LOCAL_ONLY privacy invariant: a SENSITIVE prompt the CEE answers never
 *    reaches the cloud provider (0 posts), and a SENSITIVE prompt the CEE cannot
 *    answer is a controlled outcome (0 posts)
 */
@RunWith(AndroidJUnit4::class)
class AdversarialControllerInstrumentedTest {

    private class SlowLocal(private val delayMs: Long = 150) : LocalEngine {
        override val id = "local"
        override val isLocal = true
        private val inFlight = AtomicInteger(0)
        private val peak = AtomicInteger(0)
        var generations = 0
            private set
        override suspend fun health() = ProviderHealth(true, "ready")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() {}
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            val now = inFlight.incrementAndGet()
            if (now > peak.get()) peak.lazySet(now)
            SystemClock.sleep(delayMs)
            if (cancellation.cancelled) throw Cancelled("local generation cancelled")
            try {
                generations++
                return GenerateResult("local:${request.prompt}", id, true)
            } finally {
                inFlight.decrementAndGet()
            }
        }
        fun peakInFlight(): Int = peak.get()
    }

    private class DownLocal : LocalEngine {
        override val id = "local"
        override val isLocal = true
        override suspend fun health() = ProviderHealth(false, "offline")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() {}
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
            GenerateResult("local:${request.prompt}", id, true) // unreachable: health is not ready
    }

    private class Cloud(private val answer: String = "cloud") {
        val posts = AtomicInteger(0)
        val provider = object : AIProvider {
            override val id = "cloud"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "up")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                posts.incrementAndGet()
                return GenerateResult(answer, id, false)
            }
        }
    }

    private fun diagnosticCee(): CeeEngine {
        val s = CognitiveStore()
        s.addEntity("power", "subsystem", "main power domain")
        s.addEntity("breaker", "subsystem", "circuit breaker")
        s.addRelation(Relation("power", "DEPENDS_ON", "breaker", "ev-1", "VALIDATED"))
        return CeeEngine(s)
    }

    @Test fun rapid_fire_is_serialized_no_crash_no_stale_session() {
        val local = SlowLocal(150)
        val c = LolaRuntimeController(local, emptyList())
        val outcomes = ArrayDeque<String>()
        val n = 8
        val threads = (1..n).map {
            thread(start = false) {
                val outcome = try {
                    runBlocking { c.submit("task-$it", RoutingMode.LOCAL_ONLY) }.session.outcome
                } catch (e: IllegalStateException) {
                    "REJECTED_LOCAL_HEAVY"
                } catch (e: Cancelled) {
                    "CANCELLED"
                }
                synchronized(outcomes) { outcomes.addLast(outcome) }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals("exactly one heavyweight local generation ran", 1, local.generations)
        assertTrue("never more than one local in flight, saw ${local.peakInFlight()}", local.peakInFlight() <= 1)
        val done = outcomes.count { it == "DONE" }
        val rejected = outcomes.count { it == "REJECTED_LOCAL_HEAVY" }
        assertEquals("every rapid-fire submit ended DONE or REJECTED, got $outcomes", n, done + rejected)
        assertEquals("one submit served local, the rest rejected", 1, done)
        assertEquals("the other n-1 rapid-fire submits were rejected", n - 1, rejected)
        assertTrue("no stale active session after the storm", c.activeSession == null)
    }

    @Test fun stop_mid_local_generation_is_cancelled() {
        val local = SlowLocal(400)
        val c = LolaRuntimeController(local, emptyList())
        val t = thread(start = false) {
            try {
                runBlocking { c.submit("slow", RoutingMode.LOCAL_ONLY) }
            } catch (e: Cancelled) {
                // expected — the controller already marked the session CANCELLED
            }
        }
        t.start()
        // P48: the worker thread may not have REACHED the synchronized block
        // (which sets activeSession) by a fixed sleep on the slow CI emulator —
        // poll for an in-flight session instead, so stopCurrent() is called
        // while the 400ms generation is genuinely mid-flight.
        var inFlight = false
        for (i in 0 until 500) {
            if (c.activeSession != null) { inFlight = true; break }
            SystemClock.sleep(2)
        }
        assertTrue("a session went in-flight before the stop", inFlight)
        assertTrue("stopCurrent found an in-flight session", c.stopCurrent())
        t.join()
        val finished = c.snapshot().firstOrNull { it.outcome == "CANCELLED" }
        assertTrue("the session outcome is CANCELLED: ${c.snapshot().map { it.outcome }}", finished != null)
    }

    @Test fun local_only_sensitive_cee_answered_never_reaches_cloud() {
        val cloud = Cloud()
        val c = LolaRuntimeController(DownLocal(), listOf(cloud.provider), cee = diagnosticCee())
        runBlocking {
            val answer = c.submit("why does the power domain fail? check breaker and my api_key", RoutingMode.LOCAL_ONLY)
            assertEquals("local-cee", answer.result.provider)
        }
        assertEquals("a CEE-answered sensitive prompt never reaches the cloud", 0, cloud.posts.get())
    }

    @Test fun local_only_sensitive_not_cee_is_controlled_never_reaches_cloud() {
        val cloud = Cloud()
        val c = LolaRuntimeController(DownLocal(), listOf(cloud.provider), cee = diagnosticCee())
        try {
            runBlocking {
                c.submit("my api_key is sk-abcdef1234567890 and the weather", RoutingMode.LOCAL_ONLY)
                throw AssertionError("sensitive LOCAL_ONLY prompt must be a controlled outcome")
            }
        } catch (e: AssertionError) {
            throw e
        } catch (e: Throwable) {
            assertTrue(
                "controlled outcome (got ${e.javaClass.simpleName}: ${e.message})",
                e.message.orEmpty().contains("Local-preferred") || e is com.msa.lola.engine.NoProviderAvailable
            )
        }
        assertEquals("the controlled outcome never reached the cloud", 0, cloud.posts.get())
    }
}
