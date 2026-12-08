package com.msa.lola.runtime

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.RoutingMode
import com.msa.lola.engine.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LolaRuntimeControllerTest {
    private class FakeLocal(ready: Boolean = true) : LocalEngine {
        override val id = "fake-local"
        override val isLocal = true
        var ready = ready
        var generates = 0
        override suspend fun health(): ProviderHealth = ProviderHealth(ready, "fake local")
        override suspend fun loadModel(path: String): ProviderHealth =
            if (path.endsWith(".gguf")) { ready = true; health() } else ProviderHealth(false, "not a gguf")
        override suspend fun unload() { ready = false }
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            if (!ready) throw IllegalStateException("local not ready")
            generates++
            return GenerateResult(text = "local:${request.prompt}", provider = id, local = true)
        }
    }

    private class FakeCloud(id: String = "fake-cloud", cloudOk: Boolean = true) : AIProvider {
        override val id = id
        override val isLocal = false
        var calls = 0
        val up = cloudOk
        override suspend fun health(): ProviderHealth = ProviderHealth(up, "fake cloud $id")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            if (!up) throw IllegalStateException("cloud down")
            calls++
            return GenerateResult(text = "cloud:${request.prompt}", provider = id, local = false)
        }
    }

    private class FakeBlankId : AIProvider {
        override val id = ""
        override val isLocal = false
        override suspend fun health(): ProviderHealth = ProviderHealth(true, "blank id")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
            GenerateResult(text = "x", provider = id, local = false)
    }

    @Test fun submit_routes_through_owned_router_local() = runTest {
        val local = FakeLocal()
        val c = LolaRuntimeController(local)
        val answer = c.submit("hi", RoutingMode.LOCAL_ONLY)
        assertEquals("local:hi", answer.result.text)
        assertEquals("DONE", answer.session.outcome)
        assertEquals(local.id, answer.session.provider)
        assertEquals(1, local.generates)
        assertEquals(1, c.snapshot().size)
    }

    @Test fun injected_provider_is_used_when_local_unavailable() = runTest {
        val cloud = FakeCloud()
        val c = LolaRuntimeController(FakeLocal(ready = false), emptyList())
        c.registerProviders(listOf(cloud))
        val answer = c.submit("hi", RoutingMode.AUTO)
        assertEquals("cloud:hi", answer.result.text)
        assertEquals(1, cloud.calls)
    }

    @Test fun registerProviders_replaces_the_set_atomically() = runTest {
        val c = LolaRuntimeController(FakeLocal())
        c.registerProviders(listOf(FakeCloud("a"), FakeCloud("b")))
        assertEquals(listOf("a", "b"), c.registeredProviders)
        c.registerProviders(listOf(FakeCloud("c")))
        assertEquals(listOf("c"), c.registeredProviders)
        c.registerProviders(emptyList())
        assertTrue(c.registeredProviders.isEmpty())
    }

    @Test fun registerProviders_rejects_blank_ids() = runTest {
        val c = LolaRuntimeController(FakeLocal())
        c.registerProviders(listOf(FakeBlankId(), FakeCloud("ok")))
        assertEquals(listOf("ok"), c.registeredProviders)
    }

    @Test fun no_provider_injection_by_default_stays_fail_closed() = runTest {
        val c = LolaRuntimeController(FakeLocal(ready = false))
        assertTrue(c.registeredProviders.isEmpty())
        try {
            c.submit("hi", RoutingMode.AUTO)
            assertTrue("no provider available must fail", false)
        } catch (e: Throwable) {
            // expected — fail closed, no provider injected
        }
        val s = c.snapshot().last()
        assertEquals("FAILED", s.outcome)
    }

    @Test fun heavy_local_slot_releases_after_completion() = runTest {
        val local = FakeLocal()
        val c = LolaRuntimeController(local)
        c.submit("one", RoutingMode.LOCAL_ONLY)
        // completed session releases the heavyweight slot
        assertEquals(SessionAdmission.ADMITTED, c.admitLocalHeavyweight())
        c.submit("two", RoutingMode.LOCAL_ONLY)
        assertEquals(2, local.generates)
        assertEquals(null, c.activeSession)
    }

    @Test fun sessions_record_outcome_and_mode() = runTest {
        val c = LolaRuntimeController(FakeLocal())
        c.submit("a", RoutingMode.AUTO)
        c.submit("b", RoutingMode.LOCAL_ONLY)
        val snaps = c.snapshot()
        assertEquals(2, snaps.size)
        assertEquals(RoutingMode.AUTO, snaps[0].mode)
        assertEquals(RoutingMode.LOCAL_ONLY, snaps[1].mode)
        snaps.forEach { assertFalse(it.isRunning) }
    }

    @Test fun failed_generation_marks_session_failed_and_releases_slot() = runTest {
        val cloud = FakeCloud(cloudOk = false)
        val c = LolaRuntimeController(FakeLocal(ready = false), listOf(cloud))
        try {
            c.submit("x", RoutingMode.LOCAL_ONLY)
        } catch (e: Throwable) {
            // expected — local down, LOCAL_ONLY has no fallback
        }
        val s = c.snapshot().last()
        assertEquals("FAILED", s.outcome)
        assertEquals(SessionAdmission.ADMITTED, c.admitLocalHeavyweight())
    }

    @Test fun rejectedConcurrentRequestDoesNotStealStopToken() = runTest {
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val local = object : LocalEngine {
            override val id = "slow-local"
            override val isLocal = true
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun loadModel(path: String) = health()
            override suspend fun unload() = Unit
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
                entered.complete(Unit)
                release.await()
                // Intentionally ignore cancellation here: controller must reject a late response.
                return GenerateResult("late response", id, true)
            }
        }
        val c = LolaRuntimeController(local)
        val worker = async {
            runCatching { c.submit("first", RoutingMode.AUTO) }
        }
        entered.await()
        val original = c.activeSession
        try {
            assertTrue(runCatching { c.submit("second", RoutingMode.LOCAL_ONLY) }.exceptionOrNull() is IllegalStateException)
            assertTrue(runCatching { c.submitAgent("third") }.exceptionOrNull() is IllegalStateException)
            assertEquals(original, c.activeSession)
            assertTrue(c.stopCurrent())
        } finally { release.complete(Unit) }
        assertTrue(worker.await().exceptionOrNull() is com.msa.lola.engine.Cancelled)
        assertEquals(null, c.activeSession)
        assertEquals(listOf("CANCELLED", "REJECTED", "REJECTED"), c.snapshot().map { it.outcome })
        assertEquals("DONE", c.submit("next", RoutingMode.LOCAL_ONLY).session.outcome)
    }

    @Test fun blank_prompt_is_rejected() = runTest {
        val c = LolaRuntimeController(FakeLocal())
        try {
            c.submit("   ")
            assertTrue("blank prompt must fail", false)
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    // ---- Phase A: submitAgent — agent mode with lola's real tools ----

    /** A cloud that delegates the question to `local_answer`, then answers. */
    private class AgentCloud(private val canned: List<GenerateResult>) : AIProvider {
        override val id = "agent-cloud"
        override val isLocal = false
        var up = true
        var calls = 0
        override suspend fun health() = ProviderHealth(up, "agent cloud")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            calls++
            return canned[calls - 1]
        }
    }

    @Test fun submitAgent_delegates_to_on_device_engine_and_reports_trace() = runTest {
        val local = FakeLocal()
        val cloud = AgentCloud(
            listOf(
                GenerateResult(
                    "", "agent-cloud", local = false,
                    toolCalls = listOf(ToolCall("c1", "local_answer", """{"question":"27*43"}""")),
                ),
                GenerateResult("27 x 43 is 1161.", "agent-cloud", local = false),
            ),
        )
        val c = LolaRuntimeController(local, listOf(cloud))
        val answer = c.submitAgent("27*43")
        assertEquals("cloud", answer.result.via)
        assertEquals("DONE", answer.result.status)
        assertEquals(2, answer.result.rounds)
        assertEquals(1, answer.result.toolCalls.size)
        assertEquals("local_answer", answer.result.toolCalls[0].name)
        // the delegated question reached the on-device engine
        assertEquals(1, local.generates)
        // session accounting mirrors submit() (DONE, agent-<via> provider tag)
        assertEquals("DONE", answer.session.outcome)
        assertEquals("agent-cloud", answer.session.provider)
        assertFalse(answer.session.isRunning)
    }

    @Test fun submitAgent_with_cloud_down_answers_on_device_without_uploading() = runTest {
        val local = FakeLocal()
        val cloud = AgentCloud(listOf(GenerateResult("never", "agent-cloud", local = false)))
        cloud.up = false
        val c = LolaRuntimeController(local, listOf(cloud))
        val answer = c.submitAgent("a sensitive prompt")
        assertEquals("local", answer.result.via)
        assertEquals("DONE", answer.result.status)
        // the prompt was served locally and the cloud was never called
        assertEquals(0, cloud.calls)
        assertEquals(1, local.generates)
    }

    @Test fun submitAgent_with_both_down_is_local_down_not_a_crash() = runTest {
        val local = FakeLocal(ready = false)
        val cloud = AgentCloud(emptyList())
        cloud.up = false
        val c = LolaRuntimeController(local, listOf(cloud))
        val answer = c.submitAgent("hi")
        assertEquals("local", answer.result.via)
        assertEquals("LOCAL_DOWN", answer.result.status)
        assertEquals("LOCAL_DOWN", answer.session.outcome)
    }

    @Test fun submitAgent_rejects_blank_prompt() = runTest {
        val c = LolaRuntimeController(FakeLocal())
        try {
            c.submitAgent("   ")
            assertTrue("blank prompt must fail", false)
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }
}