package com.msa.lola.knowledge

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.content.Context

@RunWith(RobolectricTestRunner::class)
class EntityKnowledgeDatabaseTest {
    @Test fun persistsImportedFactsAndRejectsOverwritesAtomically() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("entity_knowledge.db")
        val db = EntityKnowledgeDatabase(context)
        try {
            assertTrue(db.find("what is gguf")!!.curated)
            assertEquals(1, db.importPack("entity\tquestion\tanswer\tsource\nmanual\tWhat is X?\tY\tManual p4".byteInputStream()))
            assertFalse(db.find("what is x")!!.curated)
            val before = db.count()
            val invalid = "entity\tquestion\tanswer\tsource\nx\tNew alias\tY\tManual\nx\twhat is gguf\twrong\tManual"
            assertTrue(runCatching { db.importPack(invalid.byteInputStream()) }.isFailure)
            assertEquals(before, db.count())
            assertNull(db.find("new alias"))
        } finally {
            db.close()
        }
        val reopened = EntityKnowledgeDatabase(context)
        try {
            assertEquals("Y", reopened.find("what is x")!!.answer)
        } finally {
            reopened.close()
            context.deleteDatabase("entity_knowledge.db")
        }
    }
}
