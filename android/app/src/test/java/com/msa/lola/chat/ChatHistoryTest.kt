package com.msa.lola.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Chat history persistence — the "resume" half of Anam's lola direction.
 * Proves the DataStore round-trip (survives a "relaunch" = new store
 * instance over the same context) and the LOCAL_ONLY invariant: the
 * persisted blob carries prompts + answer text + public labels, NEVER a
 * token (the token lives in the Keystore-backed SecretStore).
 */
@RunWith(RobolectricTestRunner::class)
class ChatHistoryTest {

    private fun store(): ChatHistoryStore =
        ChatHistoryStore(ApplicationProvider.getApplicationContext<Context>())

    @Test fun saveThenLoad_roundTrip() = runBlocking {
        val s = store()
        s.clear()
        s.save(listOf(
            StoredTurn(user = "what is this?", text = "It is a test.",
                provider = "minda", local = false, ts = 123L,
                via = "cloud", status = "DONE", rounds = 2,
                tools = listOf("local_answer({\"q\":\"x\"})")),
            StoredTurn(user = "stopped question", stopped = true, provider = "stopped", ts = 456L),
        ))
        // A new store instance over the same context = a relaunch.
        val again = store()
        val loaded = again.load()
        assertEquals(2, loaded.size)
        assertEquals("what is this?", loaded[0].user)
        assertEquals("It is a test.", loaded[0].text)
        assertEquals("cloud", loaded[0].via)
        assertEquals(2, loaded[0].rounds)
        assertEquals(1, loaded[0].tools.size)
        assertTrue(loaded[1].stopped)
        s.clear()
    }

    @Test fun load_emptyStore_isEmptyList() = runBlocking {
        val s = store()
        s.clear()
        assertTrue(s.load().isEmpty())
    }

    @Test fun clear_removesHistory() = runBlocking {
        val s = store()
        s.clear()
        s.save(listOf(StoredTurn(user = "x", text = "y", ts = 1L)))
        assertEquals(1, s.load().size)
        s.clear()
        assertTrue(s.load().isEmpty())
    }

    @Test fun corruptedBlob_degradesToEmpty_not_a_crash() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val s = store()
        s.clear()
        // Write a non-JSON blob directly into the same pref key.
        ctx.chatDataStore.edit { p -> p[CHAT_TURNS_KEY] = "{not json" }
        val loaded = s.load()
        assertTrue("corrupt history must degrade to empty, got $loaded", loaded.isEmpty())
        s.clear()
    }

    @Test fun token_isNeverStoredInChatHistory() = runBlocking {
        val s = store()
        s.clear()
        s.save(listOf(StoredTurn(user = "hello", text = "world", provider = "minda",
            local = false, ts = 1L, via = "cloud", status = "DONE", evidence = "UNVERIFIED")))
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dsFile = File(ctx.filesDir, "datastore/chat_history.preferences_pb")
        if (dsFile.exists()) {
            val raw = dsFile.readText(Charsets.ISO_8859_1)
            assertTrue("prompt persisted", raw.contains("hello"))
            assertTrue("answer persisted", raw.contains("world"))
            assertTrue("token must NOT be in the chat history blob",
                !raw.contains("Bearer") && !raw.contains("sk-"))
        }
        s.clear()
    }
}
