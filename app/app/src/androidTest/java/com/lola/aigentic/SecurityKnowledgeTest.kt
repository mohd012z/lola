package com.lola.aigentic

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SecurityKnowledgeTest {
    @Test fun sqliteFtsScopeAndDeletionSurviveRestart(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="test-knowledge-"+java.util.UUID.randomUUID()+".db"
        try {
            val a=KnowledgeStore(ctx,name)
            val id=a.add("alpha","Invoice calculation","invoiceTotal uses subtotal")
            a.add("beta","Invoice calculation","invoiceTotal other workspace")
            a.add(null,"Invoice rule","invoiceTotal general note")
            assertEquals(2,a.search("invoiceTotal","alpha").size)
            assertFalse(a.context("invoiceTotal","alpha").contains("other workspace"))
            a.close()
            val reopened=KnowledgeStore(ctx,name)
            try {
                assertEquals("invoiceTotal uses subtotal",reopened.note("alpha",id)?.body)
                assertNull(reopened.note("beta",id))
                assertFalse(reopened.delete("beta",id))
                assertTrue(reopened.delete("alpha",id))
                assertNull(reopened.note("alpha",id))
                assertEquals(1,reopened.search("invoiceTotal","alpha").size)
                assertTrue(reopened.search("missing\" OR *","alpha").isEmpty())
            }finally{reopened.close()}
        }finally{ctx.deleteDatabase(name)}
    }
    @Test fun rankedKnowledgeAndInertCandidatesSurviveRestart(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="ranked-knowledge-"+java.util.UUID.randomUUID()+".db"
        try{
            var original=0L
            KnowledgeStore(ctx,name).use{db->
                original=db.add("alpha","pump calibration","flow procedure")
                repeat(23){db.add("alpha","pump","generic")}
                db.add("beta","pump calibration flow","private beta")
                db.add(null,"pump calibration","global note")
                db.recordPatchOutcome("alpha","invalid_contract")
                db.recordPatchOutcome("alpha","anchor_verified")
            }
            KnowledgeStore(ctx,name).use{db->
                val ranked=db.search("pump calibration flow","alpha")
                assertEquals(12,ranked.size)
                assertEquals(original,ranked.first().id)
                assertTrue(ranked.none{it.scope=="beta"})
                assertTrue(db.context("pump calibration flow","alpha").contains("flow procedure"))
                val before=db.command("/skill list","alpha")
                val report=db.command("/skill candidates","alpha")!!
                assertTrue(report.contains("UNVALIDATED CANDIDATE"))
                assertTrue(report.contains("1 invalid patch contracts"))
                assertTrue(report.contains("functional success not established"))
                assertEquals(before,db.command("/skill list","alpha"))
                assertTrue(db.command("/skill candidates","beta")!!.contains("No evidence-derived"))
                assertTrue(db.delete("alpha",original))
                assertTrue(db.search("pump calibration flow","alpha").none{it.id==original})
            }
        }finally{ctx.deleteDatabase(name)}
    }
    @Test fun userCreatedAgentPersistsAndResolvesExplicitRequest(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="test-agent-"+java.util.UUID.randomUUID()+".db"
        try {
            KnowledgeStore(ctx,name).use{it.saveAgent("hermes","Explain root cause and tests.")}
            KnowledgeStore(ctx,name).use{db->
                val agent=db.invocation("/agent run hermes | explain Kotlin")!!
                assertEquals("hermes",agent.name)
                assertEquals("explain Kotlin",agent.request)
                assertTrue(KnowledgeRouting.template("system",agent).contains("Explain root cause and tests."))
                assertNull(db.invocation("explain Kotlin"))
                assertTrue(db.command("/agent delete hermes",null)!!.contains("Deleted"))
                assertNull(db.agent("hermes"))
            }
        }finally{ctx.deleteDatabase(name)}
    }
    @Test fun agentSkillsAreVersionPinnedAndLessonsAreScoped(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val file="test-skills-"+java.util.UUID.randomUUID()+".db"
        try{
            KnowledgeStore(ctx,file).use{db->
                db.saveAgent("hermes","Check evidence.")
                assertEquals(1,db.saveSkill("my-test","Use exact source lines."))
                db.bindSkills("hermes",listOf("coding","my-test"))
                assertEquals(2,db.saveSkill("my-test","New rule."))
                assertTrue(db.boundSkills("hermes").any{it.contains("my-test@1: Use exact source lines.")})
                db.recordPatchOutcome("alpha","invalid_contract")
                db.recordPatchOutcome("alpha","anchor_verified")
            }
            KnowledgeStore(ctx,file).use{db->
                val profile=db.invocation("/agent run hermes | repair code")!!
                assertEquals(2,profile.skills.size)
                assertTrue(KnowledgeRouting.template("system",profile).contains("Use exact source lines."))
                assertFalse(KnowledgeRouting.template("system",profile).contains("New rule."))
                assertTrue(db.lessons("alpha").contains("failures: 1"))
                assertTrue(db.lessons("beta").contains("failures: 0"))
                db.bindSkills("hermes",listOf("my-test"))
                assertTrue(db.boundSkills("hermes").single().contains("my-test@2: New rule."))
            }
        }finally{ctx.deleteDatabase(file)}
    }
    @Test fun v1DatabaseMigratesWithoutLosingNotesFtsOrAgent(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="migration-"+java.util.UUID.randomUUID()+".db"
        try{
            val old=object:android.database.sqlite.SQLiteOpenHelper(ctx,name,null,1){
                override fun onCreate(db:android.database.sqlite.SQLiteDatabase){
                    db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, scope TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL)")
                    db.execSQL("CREATE INDEX notes_scope ON notes(scope,id)")
                    db.execSQL("CREATE VIRTUAL TABLE notes_fts USING fts4(title,body,tokenize=unicode61)")
                    db.execSQL("CREATE TABLE agents (name TEXT PRIMARY KEY COLLATE NOCASE, instructions TEXT NOT NULL)")
                    db.execSQL("INSERT INTO notes(id,scope,title,body) VALUES(1,'alpha','Legacy','invoiceTotal retained')")
                    db.execSQL("INSERT INTO notes_fts(docid,title,body) VALUES(1,'Legacy','invoiceTotal retained')")
                    db.execSQL("INSERT INTO agents(name,instructions) VALUES('hermes','Legacy instructions')")
                }
                override fun onUpgrade(db:android.database.sqlite.SQLiteDatabase,a:Int,b:Int){error("fixture only")}
            }
            old.writableDatabase;old.close()
            KnowledgeStore(ctx,name).use{db->
                assertEquals("invoiceTotal retained",db.note("alpha",1)?.body)
                assertEquals(1,db.search("invoiceTotal","alpha").size)
                assertEquals("Legacy instructions",db.agent("hermes"))
                db.bindSkills("hermes",listOf("coding"))
                assertTrue(db.boundSkills("hermes").single().startsWith("coding@1"))
                assertEquals(2,db.readableDatabase.version)
            }
        }finally{ctx.deleteDatabase(name)}
    }
    @Test fun androidKeystoreMigratesLegacyKeyAndRejectsWrongIdentity(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val dir=File(ctx.cacheDir,"test-provider-"+java.util.UUID.randomUUID()).apply{mkdirs()}
        try{
            val id="test-provider"
            val secret="fixture-not-a-real-provider-key"
            ProviderStore(dir).save(Provider(id,"Test","https://example.invalid",secret,"model",true))
            val secured=ProviderStore(dir,AndroidCredentialVault)
            assertEquals(secret,secured.get(id)?.apiKey)
            val json=org.json.JSONObject(File(dir,id+".json").readText())
            assertEquals("",json.getString("api_key"))
            assertFalse(File(dir,id+".json").readText().contains(secret))
            val encrypted=json.getString("api_key_encrypted")
            assertEquals(secret,AndroidCredentialVault.open(id,encrypted))
            assertTrue(runCatching{AndroidCredentialVault.open("wrong-id",encrypted)}.isFailure)
            assertNotEquals(encrypted,AndroidCredentialVault.seal(id,secret))
        }finally{dir.deleteRecursively()}
    }
}
