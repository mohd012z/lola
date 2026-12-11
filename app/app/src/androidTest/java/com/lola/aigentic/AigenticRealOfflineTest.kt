package com.lola.aigentic

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real native inference, NOT a mocked callback. Fixture is staged by CI. */
@RunWith(AndroidJUnit4::class)
class AigenticRealOfflineTest {
    @Test fun persistentKnowledgeIsolationAndReproduction() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val db="knowledge-test-"+System.nanoTime()+".db"
        try {
            KnowledgeMemory(ctx,db).use { m ->
                assertEquals("L3",m.answer("main:a","15% daripada 200",emptyList()){""}!!.level)
                assertTrue(m.answer("main:a","/remember test fact | candidate claim | user reference",emptyList()){""}!!.text.contains("CANDIDATE"))
                assertNull(m.answer("main:a","test fact",emptyList()){""})
            }
            KnowledgeMemory(ctx,db).use { m ->
                assertTrue(m.answer("main:a","/recall 15% daripada 200",emptyList()){""}!!.text.contains("persistent result"))
                assertEquals("L2",m.answer("main:a","15% daripada 200",emptyList()){""}!!.level)
                assertFalse(m.answer("main:b","/recall 15% daripada 200",emptyList()){""}!!.text.contains("persistent result"))
                assertTrue(m.answer("main:a","/knowledge test fact",emptyList()){""}!!.text.contains("not verified"))
                assertTrue(m.answer("assistant:a","/knowledge test fact",emptyList()){""}!!.text.contains("No matching"))
                m.clear("main:a")
                assertTrue(m.answer("main:a","/knowledge test fact",emptyList()){""}!!.text.contains("No matching"))
                assertFalse(m.answer("main:a","/recall 15% daripada 200",emptyList()){""}!!.text.contains("persistent result"))
            }
        } finally { ctx.deleteDatabase(db) }
    }

    @Test fun realModelAnswersTwoOfflineRequests() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.lola.aigentic", ctx.packageName)
        val fixture = File(ctx.filesDir, "offline-smoke.gguf")
        assertEquals("Pinned model must exist", 88202816L, fixture.length())
        val root = File(ctx.cacheDir, "real-offline-smoke").apply { deleteRecursively(); mkdirs() }
        try {
            assertTrue("Native library must load", LocalGguf.isAvailable())
            val model = ModelStore(root).importModel(fixture, "smoke")
            ModelStore.saveActiveModelId(root, model.modelId)
            LocalGguf.setOffline(root, true)
            assertTrue(LocalGguf.offline(root))
            assertTrue(LocalGguf.selected(root))
            val first = LocalGguf.answer(root, "Say hello in one short sentence.", emptyList(), "You are a helpful assistant.", maxTokensOverride = 24, timeoutSeconds = 180)
            assertTrue("First native output must contain text", first.any { it.isLetterOrDigit() })
            assertTrue(LocalGguf.status().contains("Local reply complete"))
            assertFalse(LocalGguf.isBusy())
            val second = LocalGguf.answer(root, "What is 2 + 2? Answer briefly.", emptyList(), "You are a helpful assistant.", maxTokensOverride = 24, timeoutSeconds = 180)
            assertTrue("Second native output must contain text", second.any { it.isLetterOrDigit() })
            assertFalse(LocalGguf.isBusy())
            android.util.Log.i("LOLA_OFFLINE_PROOF", "Native GGUF generated two responses. First chars=${first.length}; second chars=${second.length}")
        } finally { root.deleteRecursively() }
    }
}
