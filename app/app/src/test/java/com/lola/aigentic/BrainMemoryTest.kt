package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BrainMemoryTest {
    @Test fun oldLargeGeneratedCodeCanBeFoundAndRecoveredExactly() {
        val root=Files.createTempDirectory("lola-archive-brain").toFile()
        try {
            val sessions=ChatSessions(File(root,"chat"))
            val old=sessions.create("Old coding","work-a")
            val original="// background\n".repeat(90)+"fun calculateInvoice() = 789\n"+"// more\n".repeat(100)
            sessions.append(old,ChatMessage("assistant",original))
            val current=sessions.create("Current work","work-a")
            repeat(1200){sessions.append(current,ChatMessage("user","unrelated history item "+it))}
            val brain=BrainMemory.forRoot(root)
            val result=brain.search("reuse calculateInvoice", "chat",current)
            assertEquals(1201L,result.messages)
            assertEquals(2,result.sessions)
            val hit=result.hits.single()
            assertTrue(hit.excerpt.contains("calculateInvoice"))
            assertEquals(original,brain.exact(hit.ref)?.content)
            assertTrue(brain.context("calculateInvoice","chat",current,false).contains("calculateInvoice"))
            assertTrue(brain.command("/recall "+hit.ref,"chat",current)!!.endsWith(original))
            assertEquals(1200L,sessions.count(current))
            assertEquals(original,sessions.load(old).single().content)
        } finally {root.deleteRecursively()}
    }
    @Test fun pagingCoversAllRowsAndSurvivesRestart() {
        val root=Files.createTempDirectory("lola-pages").toFile()
        try {
            val s=ChatSessions(root)
            val id=s.create("long",null)
            repeat(211){s.append(id,ChatMessage("assistant","line "+it+"\n    code"))}
            val reopened=ChatSessions(root)
            var before=Long.MAX_VALUE
            val seen=mutableListOf<Long>()
            while(true){
                val page=reopened.page(id,before,50)
                seen.addAll(page.entries.map{it.row})
                assertEquals(211L,page.total)
                if(!page.hasOlder)break
                before=page.before
            }
            assertEquals((1L..211L).toList(),seen.sorted())
            assertEquals("line 0\n    code",reopened.at(id,1)?.content)
        }finally{root.deleteRecursively()}
    }
    @Test fun scopeAndCloudOptInAndDeletionAreRespected() {
        val root=Files.createTempDirectory("lola-brain-scope").toFile()
        try {
            val s=ChatSessions(File(root,"chat"))
            val a=s.create("A","alpha")
            val b=s.create("B","beta")
            val prior=s.create("Earlier A","alpha")
            s.append(b,ChatMessage("assistant","lookupInvoice BETA_ONLY"))
            s.append(prior,ChatMessage("assistant","lookupInvoice ALPHA_OLD"))
            s.append(a,ChatMessage("assistant","lookupInvoice CURRENT"))
            s.append(a,ChatMessage("user","lookupInvoice api_key=verysecretvalue"))
            val brain=BrainMemory.forRoot(root)
            val local=brain.context("lookupInvoice","chat",a,false)
            assertTrue(local.contains("ALPHA_OLD"))
            assertFalse(local.contains("BETA_ONLY"))
            val online=brain.context("lookupInvoice","chat",a,true)
            assertTrue(online.contains("CURRENT"))
            assertFalse(online.contains("ALPHA_OLD"))
            assertFalse(online.contains("verysecretvalue"))
            assertTrue(brain.context("lookupInvoice","chat",a,true,true).contains("ALPHA_OLD"))
            assertTrue(brain.command("/memory all lookupInvoice","chat",a)!!.contains("BETA_ONLY"))
            val ref=brain.search("ALPHA_OLD","chat",a).hits.first().ref
            assertTrue(s.delete(prior))
            assertNull(brain.exact(ref))
            assertFalse(brain.context("lookupInvoice","chat",a,false).contains("ALPHA_OLD"))
        }finally{root.deleteRecursively()}
    }
    @Test fun exactReuseCreatesNewWorkWithoutModelOrSourceMutation() {
        val root=Files.createTempDirectory("lola-reuse").toFile()
        try {
            val s=ChatSessions(File(root,"chat"))
            val id=s.create("old",null)
            val fence="\u0060\u0060\u0060"
            val code="def price():\n    return 17\n"
            val original="Previous answer:\n"+fence+"python\n"+code+fence
            s.append(id,ChatMessage("assistant",original))
            val brain=BrainMemory.forRoot(root)
            val ref=brain.search("price","chat",id).hits.single().ref
            val result=brain.command("/reuse "+ref+" price.py","chat",id)!!
            assertTrue(result,result.contains("read-back verified"))
            val works=WorksStore(File(root,"works"))
            val wid=works.works().single()["id"] as String
            val saved=works.files(wid).single()
            assertEquals(code,File(saved.path).readText())
            assertEquals(ref,File(File(saved.path).parentFile,"source-ref.txt").readText())
            assertEquals(original,s.load(id).single().content)
        }finally{root.deleteRecursively()}
    }
    @Test fun localPromptIncludesSourceLabeledMemoryAndCurrentRequest() {
        val history=listOf(ChatMessage("memory","[chat/old@1#3 assistant] calculateInvoice returns subtotal"),ChatMessage("user","previous question"))
        val p=CompactPrompt.plan("repair calculateInvoice",history,"system")
        assertTrue(p.text.contains("chat/old@1#3"))
        assertTrue(p.text.contains("calculateInvoice returns subtotal"))
        assertTrue(p.text.endsWith("User: repair calculateInvoice"))
    }
}
