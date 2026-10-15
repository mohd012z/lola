package com.msa.lola.chat

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.AgentEvent
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.Cancelled
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.ToolCall
import com.msa.lola.runtime.LolaRuntimeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Phase A — chat bridge agent path.
 *
 * Proves, with zero AI and zero network, the part the pure-JVM controller test
 * cannot reach: `submitAgent` runs on `Dispatchers.Default` (the ANR guard — an
 * on-device `local_answer` must not block the main thread) and hops each agent
 * progress event back to the main dispatcher before invoking the UI callback.
 * `Dispatchers.Main` is swapped for a test dispatcher so the hop is observable.
 */
class LolaChatBridgeAgentTest {

    private class FakeLocal(ready: Boolean = true) : LocalEngine {
        override val id = "fake-local"
        override val isLocal = true
        var up = ready
        var generates = 0
        override suspend fun health() = ProviderHealth(up, "fake local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() { up = false }
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            if (!up) throw IllegalStateException("local not ready")
            generates++
            return GenerateResult("local:${request.prompt}", id, local = true)
        }
    }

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

    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun tearDown() { Dispatchers.resetMain() }

    /**
     * Cast helper. JUnit4's Java `Assert.fail` is `void` (Kotlin: Unit, NOT
     * Nothing), so `state as? Ready ?: fail(...)` leaves the elvis typed Any;
     * stdlib `error` returns Nothing and makes the elvis exactly `Ready`.
     */
    private fun readyOr(state: ChatBridgeState, msg: String): ChatBridgeState.Ready =
        state as? ChatBridgeState.Ready ?: error(msg)

    @Test fun submitAgent_returns_agent_provenance_and_tool_trace() = runTest {
        val local = FakeLocal()
        val cloud = AgentCloud(
            listOf(
                GenerateResult("", "agent-cloud", local = false,
                    toolCalls = listOf(ToolCall("c1", "local_answer", """{"question":"27*43"}"""))),
                GenerateResult("27 x 43 is 1161.", "agent-cloud", local = false),
            ),
        )
        val bridge = LolaChatBridge(LolaRuntimeController(local, listOf(cloud)))
        val state = bridge.submitAgent("27*43")
        val ready = readyOr(state, "expected Ready, got $state")
        assertEquals("agent-cloud", ready.provider)
        val a = ready.agent ?: error("agent mode must populate AgentInfo")
        assertEquals("cloud", a.via)
        assertEquals("DONE", a.status)
        assertEquals(2, a.rounds)
        assertEquals(1, a.tools.size)
        assertTrue(a.tools[0].startsWith("local_answer("))
        // the delegated question reached the on-device engine, and the answer
        // card carries the final text.
        assertEquals(1, local.generates)
        assertTrue(ready.response.answer.lead.contains("1161"))
    }

    @Test fun submitAgent_delivers_progress_events_to_the_ui_callback() = runTest {
        val local = FakeLocal()
        val cloud = AgentCloud(
            listOf(
                GenerateResult("", "agent-cloud", local = false,
                    toolCalls = listOf(ToolCall("c1", "local_answer", """{"question":"x"}"""))),
                GenerateResult("done.", "agent-cloud", local = false),
            ),
        )
        val bridge = LolaChatBridge(LolaRuntimeController(local, listOf(cloud)))
        val events = mutableListOf<AgentEvent>()
        bridge.onAgentEvent = { events.add(it) }
        bridge.submitAgent("x")
        // ROUND + TOOL_CALL + TOOL_RESULT (+ AGENT_DONE) — the UI would render
        // "round N • calling local_answer" live instead of a dead spinner.
        assertTrue("expected progress events, got ${events.map { it.phase }}", events.isNotEmpty())
        assertTrue(events.any { it.phase == "ROUND" })
        assertTrue(events.any { it.phase == "TOOL_CALL" && it.tool == "local_answer" })
        assertTrue(events.any { it.phase == "TOOL_RESULT" })
        bridge.onAgentEvent = null
    }

    @Test fun submitAgent_cloud_down_serves_local_and_never_uploads() = runTest {
        val local = FakeLocal()
        val cloud = AgentCloud(listOf(GenerateResult("never", "agent-cloud", local = false)))
        cloud.up = false
        val bridge = LolaChatBridge(LolaRuntimeController(local, listOf(cloud)))
        val state = bridge.submitAgent("a sensitive prompt")
        val ready = readyOr(state, "expected Ready, got $state")
        val a = ready.agent ?: error("agent mode must populate AgentInfo")
        assertEquals("local", a.via)
        assertEquals("agent-local", ready.provider)
        assertEquals(0, cloud.calls)
        assertEquals(1, local.generates)
    }

    @Test fun submitAgent_blank_prompt_fails_cleanly() = runTest {
        val bridge = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        val state = bridge.submitAgent("   ")
        assertTrue(state is ChatBridgeState.Failed)
    }

    // ── Phase A correctness: the sensitive-prompt privacy gate ────────────────
    // Before this slice the agent path picked the first configured cloud
    // provider unconditionally — a SENSITIVE prompt (credential-shaped) with a
    // READY cloud + Agent ON was uploaded, while the same prompt in AUTO got
    // the controlled LocalPreferred outcome. The controller now classifies
    // with the SAME rules the router uses and forces the on-device path.
    @Test fun submitAgent_sensitive_prompt_with_ready_cloud_stays_on_device() = runTest {
        val local = FakeLocal()
        val cloud = AgentCloud(listOf(GenerateResult("leaked", "agent-cloud", local = false)))
        val bridge = LolaChatBridge(LolaRuntimeController(local, listOf(cloud)))
        val state = bridge.submitAgent("please store my api key for the deployment")
        val ready = readyOr(state, "expected Ready, got $state")
        val a = ready.agent ?: error("agent mode must populate AgentInfo")
        assertEquals("local", a.via)
        assertEquals("agent-local", ready.provider)
        // the credential-shaped prompt never reached the cloud
        assertEquals(0, cloud.calls)
        assertEquals(1, local.generates)
    }

    // ── Phase A correctness: the PLAIN path (previously untested, P2-5) ──────
    @Test fun submit_normal_prompt_routes_to_cloud_and_maps_ready() = runTest {
        val local = FakeLocal(ready = false)
        val cloud = AgentCloud(listOf(GenerateResult("cloud answer", "agent-cloud", local = false)))
        val bridge = LolaChatBridge(LolaRuntimeController(local, listOf(cloud)))
        val state = bridge.submit("hello lola")
        val ready = readyOr(state, "expected Ready, got $state")
        assertEquals("cloud answer", ready.response.answer.lead)
        assertEquals(1, cloud.calls)
    }

    // A Stop (any-source Cancelled) maps to Stopped, never Failed — before
    // this slice the bridge's catch(Throwable) rendered a cancel as
    // Failed("generation cancelled"), which could overwrite a fresh Loading
    // state after a resend.
    private class CancellableCloud : AIProvider {
        override val id = "cancellable-cloud"
        override val isLocal = false
        var calls = 0
        override suspend fun health() = ProviderHealth(true, "up")
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            calls++
            if (calls >= 2) throw Cancelled("stopped mid-generation")
            return GenerateResult("first", id, local = false)
        }
    }

    @Test fun submit_cancelled_maps_to_stopped_not_failed() = runTest {
        val local = FakeLocal(ready = false)
        val cloud = CancellableCloud()
        val c = LolaRuntimeController(local, listOf(cloud))
        val bridge = LolaChatBridge(c)
        // first submit: in flight; stop it (the transport sees the abort)
        kotlinx.coroutines.coroutineScope {
            val job = kotlinx.coroutines.launch { bridge.submit("first") }
            kotlinx.coroutines.delay(10)
            assertTrue("stop must find an in-flight session", c.stopCurrent())
            job.join()
        }
        // second submit: the fake throws Cancelled -> the bridge reports
        // Stopped (the session is CANCELLED, not a failure)
        val state = bridge.submit("second")
        assertTrue("cancel must map to Stopped, got $state", state is ChatBridgeState.Stopped)
    }
}
