package com.msa.lola.database

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class ChatDatabaseTest {
    private lateinit var context: Context
    private lateinit var db: ChatDatabase
    @Before fun start(){
        context=ApplicationProvider.getApplicationContext()
        context.deleteDatabase("lola_chats_v1.db")
        db=ChatDatabase(context)
    }
    @After fun stop(){db.close();context.deleteDatabase("lola_chats_v1.db")}
    @Test fun separateChatsPersistAcrossReopen(){
        val a=db.create("A");val b=db.create("B")
        db.append(a,"user","alpha");db.append(b,"user","beta")
        db.close();db=ChatDatabase(context)
        assertEquals(listOf(ChatDatabase.Message("user","alpha")),db.messages(a))
        assertEquals(listOf(ChatDatabase.Message("user","beta")),db.messages(b))
    }
    @Test fun restoreIsIdempotentAndKeepsOrder(){
        val id=db.create("A")
        db.append(id,"user","first");db.append(id,"assistant","second")
        val snapshot=db.snapshot()
        db.deleteChat(id)
        assertEquals(1,db.restore(snapshot))
        assertEquals(0,db.restore(snapshot))
        assertEquals(listOf("first","second"),db.messages(id).map{it.text})
    }
    @Test fun restoreConflictDoesNotOverwrite(){
        val id=db.create("A");db.append(id,"user","first")
        val snapshot=db.snapshot();db.rename(id,"changed")
        assertTrue(runCatching{db.restore(snapshot)}.isFailure)
        assertEquals("changed",db.chats().single().title)
    }
    @Test fun conflictRollsBackEarlierInsertedChat(){
        val a=db.create("First");db.append(a,"user","alpha")
        val b=db.create("Second");db.append(b,"user","beta")
        // Derive actual order; no wall-clock assumptions or sleep.
        val ordered=db.chats()
        val snapshot=db.snapshot()
        val missing=ordered[0].id
        val conflict=ordered[1].id
        db.deleteChat(missing);db.rename(conflict,"Changed")
        assertTrue(runCatching{db.restore(snapshot)}.isFailure)
        assertEquals(listOf(conflict),db.chats().map{it.id})
        assertEquals("Changed",db.chats().single().title)
    }
    @Test fun contextIsBoundedToSelectedConversation(){
        val a=db.create("A");val b=db.create("B")
        db.append(a,"user","alpha");db.append(b,"user","private beta")
        val prompt=ChatDatabase.context(db.messages(a),"current")
        assertTrue(prompt.contains("alpha"))
        assertFalse(prompt.contains("private beta"))
        assertTrue(prompt.endsWith("current"))
    }
    @Test fun foreignKeyPreventsOrphans(){
        assertTrue(runCatching{db.append("missing","user","text")}.isFailure)
    }
    @Test fun deleteCascadesOnlySelectedChat(){
        val a=db.create("A");val b=db.create("B")
        db.append(a,"user","alpha");db.append(b,"user","beta")
        db.deleteChat(a)
        assertTrue(db.messages(a).isEmpty())
        assertEquals("beta",db.messages(b).single().text)
    }
}
