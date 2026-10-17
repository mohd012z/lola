package com.msa.lola.chat

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.runtime.LolaRuntimeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Multi-agent (Anam: "can create 10 agents to identify their work - can
 * select the capability professional type").
 *
 * Proves, with zero AI and zero network:
 * - the roster: create/select/delete, the 10-agent cap, unique names, honest
 *   InvalidName / NameTaken / AtCapacity results, persistence across a
 *   "relaunch" (new store instance), corrupt-blob degradation;
 * - the persona: agentPersonaPrompt is PURE — null agent = byte-identical,
 *   selected agent = its professional persona prepended;
 * - the bridge: a selected agent's persona reaches the ENGINE (the captured
 *   prompt), while the STORED history keeps the user's clean prompt + the
 *   agent's identifying label.
 */
@RunWith(RobolectricTestRunner::class)
class MultiAgentTest {

    private class CapturingLocal : LocalEngine {
        override val id = "capturing-local"
        override val isLocal = true
        var lastPrompt: String? = null
        override suspend fun health() = ProviderHealth(true, "capturing local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() {}
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
            lastPrompt = request.prompt
            return GenerateResult("echo:${request.prompt}", id, local = true)
        }
    }

    private fun store(): AgentProfileStore =
        AgentProfileStore(ApplicationProvider.getApplicationContext<Context>())

    private fun reset() = runBlocking {
        store().save(emptyList())
    }

    @Test fun capability_types_are_ten_professionals() {
        assertEquals(10, AgentCapability.entries.size)
        assertTrue(AgentCapability.entries.all { it.persona.isNotBlank() && it.label.isNotBlank() })
    }

    @Test fun create_select_delete_roundTrip() = runBlocking {
        val s = store()
        reset()
        val r = s.add("Nova", AgentCapability.SOFTWARE_ENGINEER)
        assertTrue("expected Success, got $r", r is AgentResult.Success)
        val profile = (r as AgentResult.Success).profile
        assertEquals("Nova", profile.name)
        assertEquals(AgentCapability.SOFTWARE_ENGINEER, profile.capability)
        assertEquals(1, s.list().size)
        assertEquals(profile, s.get(profile.id))
        assertTrue(s.remove(profile.id))
        assertTrue(s.list().isEmpty())
        reset()
    }

    @Test fun cap_at_ten_agents_is_honest_not_silent() = runBlocking {
        val s = store()
        reset()
        repeat(10) { i ->
            val r = s.add("Agent $i", AgentCapability.GENERALIST)
            assertTrue("add #$i must succeed, got $r", r is AgentResult.Success)
        }
        val eleventh = s.add("Agent 11", AgentCapability.GENERALIST)
        assertTrue("11th agent must be AtCapacity, got $eleventh", eleventh is AgentResult.AtCapacity)
        assertEquals(MAX_AGENTS, (eleventh as AgentResult.AtCapacity).max)
        assertEquals(10, s.list().size)
        reset()
    }

    @Test fun names_are_unique_case_insensitive() = runBlocking {
        val s = store()
        reset()
        assertTrue(s.add("Orion", AgentCapability.TEACHER) is AgentResult.Success)
        val dup = s.add("orion", AgentCapability.WRITER)
        assertTrue("duplicate must be NameTaken, got $dup", dup is AgentResult.NameTaken)
        assertEquals(1, s.list().size)
        reset()
    }

    @Test fun blank_and_long_names_are_invalid() = runBlocking {
        val s = store()
        reset()
        assertTrue(s.add("   ", AgentCapability.WRITER) is AgentResult.InvalidName)
        assertTrue(s.add("x".repeat(41), AgentCapability.WRITER) is AgentResult.InvalidName)
        assertTrue(s.list().isEmpty())
        reset()
    }

    @Test fun roster_survives_relaunch() = runBlocking {
        reset()
        val created = (store().add("Relaunch", AgentCapability.TRANSLATOR) as AgentResult.Success).profile
        val again = store()
        val loaded = again.list()
        assertEquals(1, loaded.size)
        assertEquals(created.id, loaded[0].id)
        assertEquals(AgentCapability.TRANSLATOR, loaded[0].capability)
        reset()
    }

    @Test fun corrupt_roster_degrades_to_empty_not_a_crash() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.agentsDataStore.edit { p -> p[AGENTS_LIST_KEY] = "{not json" }
        val s = store()
        assertTrue(s.list().isEmpty())
        reset()
    }

    @Test fun persona_prompt_is_byte_identical_without_an_agent() {
        val base = "Explain the GGUF format."
        assertEquals(base, agentPersonaPrompt(null, base))
    }

    @Test fun persona_prompt_prepends_the_professional_persona() {
        val agent = AgentProfile("id1", "Nova", AgentCapability.SOFTWARE_ENGINEER, 0L)
        val out = agentPersonaPrompt(agent, "Explain the GGUF format.")
        assertTrue(out.startsWith("You are \"Nova\", a Software Engineer professional."))
        assertTrue(out.contains(AgentCapability.SOFTWARE_ENGINEER.persona))
        assertTrue(out.endsWith("Explain the GGUF format."))
    }

    @Test fun selected_agent_persona_reaches_the_engine_but_history_keeps_clean_prompt() = runTest {
        val local = CapturingLocal()
        val bridge = LolaChatBridge(LolaRuntimeController(local))
        val agent = AgentProfile("id1", "Dr. Ada", AgentCapability.DATA_ANALYST, 0L)
        bridge.selectedAgent = agent
        val state = bridge.submit("Analyse this data.")
        // The ENGINE saw the persona-wrapped prompt...
        val enginePrompt = local.lastPrompt ?: error("engine never received a prompt")
        assertTrue(enginePrompt.contains("Dr. Ada") && enginePrompt.contains("Data Analyst"))
        assertTrue(enginePrompt.endsWith("Analyse this data."))
        // ...but the STORED history keeps the user's clean prompt + the label.
        bridge.recordTurn(StoredTurn(user = "Analyse this data.", text = "answer", provider = "capturing-local",
            local = true, ts = 1L))
        val turn = bridge.history.last()
        assertEquals("Analyse this data.", turn.user)
        assertEquals("Dr. Ada (Data Analyst)", turn.agent)
        val ready = state as ChatBridgeState.Ready
        assertEquals("capturing-local", ready.provider)
        assertTrue(ready.local)
        assertTrue(ready.response.answer.lead.endsWith("Analyse this data."))
    }
}
