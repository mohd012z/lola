package com.msa.lola.chat

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth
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
 * Bridge conversation history — recordTurn accumulates the on-screen log and
 * persists it (when a store is wired); resume() restores it (the "relaunch
 * resume"); newChat() clears both. Proven through the REAL bridge + a fake
 * controller answer (zero AI, zero network).
 */
class LolaChatBridgeHistoryTest {

    private class FakeLocal : LocalEngine {
        override val id = "fake-local"
        override val isLocal = true
        override suspend fun health() = ProviderHealth(true, "fake local")
        override suspend fun loadModel(path: String) = health()
        override suspend fun unload() {}
        override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
            GenerateResult("local:${request.prompt}", id, local = true)
    }

    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun recordTurn_accumulates_history_in_order() = runTest {
        val bridge = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        bridge.recordTurn(StoredTurn(user = "q1", text = "a1", provider = "local", ts = 1L))
        bridge.recordTurn(StoredTurn(user = "q2", text = "a2", provider = "local", ts = 2L))
        assertEquals(2, bridge.history.size)
        assertEquals("q1", bridge.history[0].user)
        assertEquals("a2", bridge.history[1].text)
    }

    @Test fun recordTurn_persists_when_a_store_is_wired() = runTest {
        val store = RecordingStore()
        val bridge = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        bridge.historyStore = store
        bridge.recordTurn(StoredTurn(user = "q1", text = "a1", ts = 1L))
        assertEquals(1, store.saved.size)
        assertEquals("q1", store.saved.lastOrNull()!!.user)
        // A fresh bridge with the same store RESUMES the conversation.
        val again = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        again.historyStore = store
        assertTrue(again.resume())
        assertEquals(1, again.history.size)
        assertEquals("q1", again.history[0].user)
    }

    @Test fun resume_with_no_store_is_false_and_empty() = runTest {
        val bridge = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        assertTrue(!bridge.resume())
        assertTrue(bridge.history.isEmpty())
    }

    @Test fun newChat_clears_history_and_store() = runTest {
        val store = RecordingStore()
        val bridge = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        bridge.historyStore = store
        bridge.recordTurn(StoredTurn(user = "q1", text = "a1", ts = 1L))
        assertEquals(1, bridge.history.size)
        bridge.newChat()
        assertTrue(bridge.history.isEmpty())
        assertTrue("newChat must clear the persisted store", store.cleared)
        // ...and a relaunch after newChat finds nothing.
        val again = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        again.historyStore = store
        assertTrue(!again.resume())
    }

    @Test fun failed_turn_records_the_error_not_a_fake_answer() = runTest {
        val bridge = LolaChatBridge(LolaRuntimeController(FakeLocal()))
        bridge.historyStore = RecordingStore()
        val state = bridge.submit("   ") // blank -> Failed("Enter a message.")
        assertTrue(state is ChatBridgeState.Failed)
        val failed = state as ChatBridgeState.Failed
        bridge.recordTurn(StoredTurn(user = "   ", error = failed.message, provider = "error"))
        val turn = bridge.history.last()
        assertTrue(turn.error.isNotBlank())
        assertTrue(turn.text.isEmpty())
    }

    /** In-memory store double with the same contract as ChatHistoryStore. */
    private class RecordingStore : ChatHistoryStore(android.app.Application()) {
        var saved: List<StoredTurn> = emptyList()
        var cleared = false
        override suspend fun load(): List<StoredTurn> = saved
        override suspend fun save(turns: List<StoredTurn>) { saved = turns }
        override suspend fun clear() { cleared = true; saved = emptyList() }
    }
}
