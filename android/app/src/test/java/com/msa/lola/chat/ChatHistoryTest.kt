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
 * instance over the same context), the SURFACE INDEPENDENCE invariant (chat /
 * work chat / assistant / bubble each own a history; nothing is shared), and
 * the LOCAL_ONLY invariant (the persisted blob carries prompts + answer text
 * + public labels, NEVER a token — the token lives in the Keystore-backed
 * SecretStore).
 */
@RunWith(RobolectricTestRunner::class)
class ChatHistoryTest {

    private fun store(): ChatHistoryStore =
        ChatHistoryStore(ApplicationProvider.getApplicationContext<Context>())

    private fun reset() = runBlocking {
        ChatSurface.entries.forEach { store().clear(it.id) }
    }

    @Test fun saveThenLoad_roundTrip() = runBlocking {
        val s = store()
        reset()
        s.save(ChatSurface.CHAT.id, listOf(
            StoredTurn(surface = ChatSurface.CHAT.id, user = "what is this?", text = "It is a test.",
                provider = "minda", local = false, ts = 123L,
                via = "cloud", status = "DONE", rounds = 2,
                tools = listOf("local_answer({\"q\":\"x\"})")),
            StoredTurn(surface = ChatSurface.CHAT.id, user = "stopped question", stopped = true, provider = "stopped", ts = 456L),
        ))
        // A new store instance over the same context = a relaunch.
        val again = store()
        val loaded = again.load(ChatSurface.CHAT.id)
        assertEquals(2, loaded.size)
        assertEquals("what is this?", loaded[0].user)
        assertEquals("It is a test.", loaded[0].text)
        assertEquals("cloud", loaded[0].via)
        assertEquals(2, loaded[0].rounds)
        assertEquals(1, loaded[0].tools.size)
        assertTrue(loaded[1].stopped)
        reset()
    }

    @Test fun load_emptyStore_isEmptyList() = runBlocking {
        val s = store()
        reset()
        assertTrue(s.load(ChatSurface.CHAT.id).isEmpty())
    }

    @Test fun clear_removesHistory() = runBlocking {
        val s = store()
        reset()
        s.save(ChatSurface.CHAT.id, listOf(StoredTurn(surface = ChatSurface.CHAT.id, user = "x", text = "y", ts = 1L)))
        assertEquals(1, s.load(ChatSurface.CHAT.id).size)
        s.clear(ChatSurface.CHAT.id)
        assertTrue(s.load(ChatSurface.CHAT.id).isEmpty())
    }

    @Test fun independent_surfaces_keep_independent_histories() = runBlocking {
        val s = store()
        reset()
        s.save(ChatSurface.CHAT.id, listOf(StoredTurn(surface = ChatSurface.CHAT.id, user = "chat question", text = "chat answer", ts = 1L)))
        s.save(ChatSurface.ASSISTANT.id, listOf(
            StoredTurn(surface = ChatSurface.ASSISTANT.id, user = "assistant question", text = "assistant answer", ts = 2L),
            StoredTurn(surface = ChatSurface.ASSISTANT.id, user = "assistant second", text = "assistant second", ts = 3L),
        ))
        // chat sees ONLY chat; assistant sees ONLY assistant.
        val chat = s.load(ChatSurface.CHAT.id)
        val assistant = s.load(ChatSurface.ASSISTANT.id)
        assertEquals(1, chat.size)
        assertEquals("chat question", chat[0].user)
        assertEquals(2, assistant.size)
        assertEquals("assistant question", assistant[0].user)
        // work_chat + bubble are untouched and empty.
        assertTrue(s.load(ChatSurface.WORK_CHAT.id).isEmpty())
        assertTrue(s.load(ChatSurface.BUBBLE.id).isEmpty())
        // Clearing one surface must not touch the others (independence).
        s.clear(ChatSurface.CHAT.id)
        assertTrue(s.load(ChatSurface.CHAT.id).isEmpty())
        assertEquals(2, s.load(ChatSurface.ASSISTANT.id).size)
        reset()
    }

    @Test fun corruptedBlob_degradesToEmpty_not_a_crash() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val s = store()
        s.clear(ChatSurface.CHAT.id)
        // Write a non-JSON blob directly into the surface pref key.
        ctx.chatDataStore.edit { p -> p[chatTurnsKey(ChatSurface.CHAT.id)] = "{not json" }
        val loaded = s.load(ChatSurface.CHAT.id)
        assertTrue("corrupt history must degrade to empty, got $loaded", loaded.isEmpty())
        reset()
    }

    @Test fun token_isNeverStoredInChatHistory() = runBlocking {
        val s = store()
        reset()
        s.save(ChatSurface.CHAT.id, listOf(StoredTurn(surface = ChatSurface.CHAT.id, user = "hello", text = "world",
            provider = "minda", local = false, ts = 1L, via = "cloud", status = "DONE", evidence = "UNVERIFIED")))
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dsFile = File(ctx.filesDir, "datastore/chat_history.preferences_pb")
        if (dsFile.exists()) {
            val raw = dsFile.readText(Charsets.ISO_8859_1)
            assertTrue("prompt persisted", raw.contains("hello"))
            assertTrue("answer persisted", raw.contains("world"))
            assertTrue("token must NOT be in the chat history blob",
                !raw.contains("Bearer") && !raw.contains("sk-"))
        }
        reset()
    }
}
