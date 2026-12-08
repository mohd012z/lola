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
    @Test fun incrementalIndexReadsOnlyCandidateRowsAndRebuildsAfterCorruption() {
        val root=Files.createTempDirectory("lola-brain-index").toFile()
        try {
            val s=ChatSessions(root)
            val id=s.create("archive",null)
            repeat(1000){s.append(id,ChatMessage("user","irrelevant "+it))}
            s.append(id,ChatMessage("assistant","fun invoiceTotal() = 7\n"))
            val hits=mutableListOf<Long>()
            val first=s.visitMatching(id,setOf("invoicetotal"),emptySet()){row,_->hits.add(row)}
            assertTrue(first.indexed)
            assertEquals(1001L,first.total)
            assertEquals(1001L,first.newRows)
            assertEquals(1L,first.candidates)
            assertEquals(listOf(1001L),hits)
            val second=ChatSessions(root).visitMatching(id,setOf("invoicetotal"),emptySet()){_,_->}
            assertEquals(0L,second.newRows)
            s.append(id,ChatMessage("assistant","invoiceTotal updated"))
            val third=s.visitMatching(id,setOf("invoicetotal"),emptySet()){_,_->}
            assertEquals(1L,third.newRows)
            assertEquals(2L,third.candidates)
            assertEquals("fun invoiceTotal() = 7\n",s.at(id,1001)?.content)
            assertEquals(listOf(1001L,1002L),s.page(id,limit=2).entries.map{it.row})
            File(root,id+"/brain-v1.terms").writeText("broken")
            val rebuilt=s.visitMatching(id,setOf("invoicetotal"),emptySet()){_,_->}
            assertTrue(rebuilt.indexed)
            assertEquals(1002L,rebuilt.newRows)
            assertEquals(2L,rebuilt.candidates)
            assertTrue(s.delete(id))
            assertFalse(File(root,id).exists())
        }finally{root.deleteRecursively()}
    }
    @Test fun onlineRunnerReallyReceivesOldScopedMemoryAndCommandsDoNotCallProvider() {
        val root=Files.createTempDirectory("lola-online-recall").toFile()
        try {
            val sessions=ChatSessions(File(root,"chat"))
            val old=sessions.create("Old","alpha")
            val current=sessions.create("Current","alpha")
            val other=sessions.create("Other","beta")
            sessions.append(old,ChatMessage("assistant","fun invoiceTotal() = CROSS_SESSION_CODE"))
            sessions.append(other,ChatMessage("assistant","invoiceTotal OTHER_WORK_SECRET"))
            sessions.append(current,ChatMessage("assistant","invoiceTotal OLD_SAME_SESSION"))
            repeat(100){sessions.append(current,ChatMessage("user","unrelated message "+it))}
            val providers=ProviderStore(File(root,"providers"))
            providers.save(Provider("stub","stub","https://example.invalid","","test",true))
            var calls=0
            var received=""
            var cross=false
            val client=object:ChatClient(){
                override fun complete(p:Provider,messages:List<ChatMessage>):String {
                    calls++;received=messages.joinToString("\n"){it.content};return "answer"
                }
            }
            val runner=ChatRunner(providers,sessions,client,{error("planner not required")},{"system"},{"work"},{""},brain=BrainMemory.forRoot(root),crossOnlineRecall={cross})
            runner.activeSession=current
            runner.run("reuse invoiceTotal",false)
            assertTrue(received.contains("OLD_SAME_SESSION"))
            assertFalse(received.contains("CROSS_SESSION_CODE"))
            cross=true
            runner.run("reuse invoiceTotal",false)
            assertTrue(received.contains("CROSS_SESSION_CODE"))
            assertFalse(received.contains("OTHER_WORK_SECRET"))
            val before=calls
            runner.run("/memory all invoiceTotal",true)
            assertEquals(before,calls)
            assertTrue(sessions.load(current).last().content.contains("OTHER_WORK_SECRET"))
        }finally{root.deleteRecursively()}
    }
    @Test fun historicalFailuresAreLabeledAndExcludedFromOnlineContext() {
        val root=Files.createTempDirectory("lola-brain-lessons").toFile()
        try {
            val s=ChatSessions(File(root,"chat"))
            val id=s.create("History",null)
            s.append(id,ChatMessage("user","Must preserve invoiceTotal API"))
            s.append(id,ChatMessage("assistant","[LOCAL error] invoiceTotal timeout"))
            s.append(id,ChatMessage("tool","E1 observed: invoiceTotal source exists"))
            s.append(id,ChatMessage("assistant","fun invoiceTotal() = 7"))
            val brain=BrainMemory.forRoot(root)
            val local=brain.context("invoiceTotal","chat",id,false)
            assertTrue(local.contains("prior failure; not success"))
            assertTrue(local.contains("historical tool observation"))
            val online=brain.context("invoiceTotal","chat",id,true)
            assertFalse(online.contains("timeout"))
            assertFalse(online.contains("E1 observed:"))
            val digest=brain.command("/memory summary","chat",id)!!
            assertTrue(digest.contains("User requirements"))
            assertTrue(digest.contains("Prior failures"))
            assertTrue(digest.contains("invoiceTotal"))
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
