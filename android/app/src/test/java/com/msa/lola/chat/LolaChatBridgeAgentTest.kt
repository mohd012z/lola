package com.msa.lola.chat

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.AgentEvent
import com.msa.lola.engine.Cancellation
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
        assertEquals("local_answer", a.tools[0]) // Redacted: no raw arguments in UI trace.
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
}
