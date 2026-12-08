package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class KnowledgePrivacyTest {
    @Test fun localDerivedRepliesStayRecallableButNotAutomaticCloudContext(){
        val m=ChatMessage("assistant",KnowledgeRouting.localReply("private invoiceTotal source"))
        assertTrue(BrainMemory.usable(m))
        assertFalse(BrainMemory.safeForOnline(m))
        assertTrue(ConversationContext.history(listOf(m)).isEmpty())
        assertFalse(BrainMemory.safeForOnline(ChatMessage("user","/kb add private | invoiceTotal")))
        assertFalse(BrainMemory.safeForOnline(ChatMessage("assistant","[KNOWLEDGE] confidential note")))
    }
    @Test fun localConversationProvenanceSurvivesRestartWithoutChangingText(){
        val root=Files.createTempDirectory("lola-private-history").toFile()
        try {
            val sessions=ChatSessions(root)
            val id=sessions.create("private",null)
            val original=ChatMessage("user","private invoiceTotal\n    source",true)
            sessions.append(id,original)
            sessions.append(id,ChatMessage("assistant","private invoiceTotal result",true))
            sessions.append(id,ChatMessage("user","online invoiceTotal"))
            val reopened=ChatSessions(root)
            assertEquals(original,reopened.at(id,1))
            assertEquals(original.content,reopened.load(id).first().content)
            assertTrue(BrainMemory.usable(original))
            assertFalse(BrainMemory.safeForOnline(original))
            val context=ConversationContext.history(reopened.load(id))
            assertEquals(listOf(ChatMessage("user","online invoiceTotal")),context)
            val brain=BrainMemory(listOf(BrainMemory.Archive("chat",reopened)))
            assertTrue(brain.context("invoiceTotal","chat",id,false).contains("private invoiceTotal"))
            assertFalse(brain.context("invoiceTotal","chat",id,true).contains("private invoiceTotal"))
        }finally{root.deleteRecursively()}
    }
    @Test fun cloudAgentDoesNotExecuteLocalToolsOrLeakOfflineTurns(){
        val root=Files.createTempDirectory("lola-private-route").toFile()
        try{
            val sessions=ChatSessions(File(root,"chat"))
            val providers=ProviderStore(File(root,"providers"))
            providers.save(Provider("stub","stub","https://example.invalid","","model",true))
            var offline=true
            var calls=0
            var wire=""
            val client=object:ChatClient(){
                override fun complete(p:Provider,messages:List<ChatMessage>):String{calls++;wire=messages.joinToString("\n"){it.content};return "cloud"}
            }
            val r=ChatRunner(providers,sessions,client,{error("local tools must not run")},{"system"},{"PRIVATE_WORKSPACE"},{"status"},
                localOnly={offline},localSelected={true},localAnswer={_,_,_->"SECRET_PRIVATE_RESPONSE"})
            r.run("SECRET_PRIVATE_REQUEST invoiceTotal",false)
            offline=false
            r.run("analyse invoiceTotal",true)
            assertEquals(1,calls)
            assertFalse(wire.contains("SECRET_PRIVATE"))
            assertFalse(wire.contains("PRIVATE_WORKSPACE"))
            assertEquals("SECRET_PRIVATE_REQUEST invoiceTotal",sessions.load(r.activeSession!!).first().content)
        }finally{root.deleteRecursively()}
    }
    @Test fun privateAttachmentDraftIsRejectedBeforeProviderCall(){
        val root=Files.createTempDirectory("lola-private-attachment").toFile()
        try{
            val sessions=ChatSessions(File(root,"chat"))
            val providers=ProviderStore(File(root,"providers"))
            providers.save(Provider("stub","stub","https://example.invalid","","model",true))
            val client=object:ChatClient(){
                override fun complete(p:Provider,messages:List<ChatMessage>):String=error("No provider call for private attachment")
            }
            val runner=ChatRunner(providers,sessions,client,{error("No planner")},{"system"},{""},{""})
            val draft="Attached file \"private.kt\" (10 bytes):\nSECRET_SOURCE"
            runner.run(draft,false)
            val log=sessions.load(runner.activeSession!!)
            assertTrue(log.first().localOnly)
            assertTrue(log.last().content.contains("No files were sent"))
            assertFalse(BrainMemory.safeForOnline(ChatMessage("user",draft)))
        }finally{root.deleteRecursively()}
    }
    @Test fun profileUsesLocalModelAndKnowledgeAndNeverCloud(){
        val root=Files.createTempDirectory("lola-profile-routing").toFile()
        try{
            val sessions=ChatSessions(File(root,"chat"))
            val providers=ProviderStore(File(root,"providers"))
            providers.save(Provider("stub","stub","https://example.invalid","","model",true))
            val access=object:KnowledgeAccess{
                override fun command(text:String,scope:String?):String?=null
                override fun invocation(text:String):KnowledgeAccess.Invocation?=
                    if(text.startsWith("/agent run "))KnowledgeAccess.Invocation("hermes","Check source and tests.","invoiceTotal")else null
                override fun context(query:String,scope:String?)="[KB#1] invoiceTotal is private"
            }
            var localCalls=0
            var cloudCalls=0
            var offline=true
            val client=object:ChatClient(){
                override fun complete(p:Provider,messages:List<ChatMessage>):String{cloudCalls++;return "cloud"}
            }
            val r=ChatRunner(providers,sessions,client,{error("planner must not run")},{"system"},{""},{""},
                localOnly={offline},localSelected={true},localAnswer={q,h,t->
                    localCalls++;assertEquals("invoiceTotal",q)
                    assertTrue(t.contains("Check source and tests."))
                    assertTrue(h.any{it.role=="memory"&&it.content.contains("KB#1")})
                    "local model response"
                },knowledge=access)
            r.run("/agent run hermes | invoiceTotal",true)
            assertEquals(1,localCalls);assertEquals(0,cloudCalls)
            assertTrue(sessions.load(r.activeSession!!).last().content.contains("local model response"))
            offline=false
            r.run("/agent run hermes | invoiceTotal",true)
            assertEquals(1,localCalls);assertEquals(0,cloudCalls)
            assertTrue(sessions.load(r.activeSession!!).last().content.contains("Select Local Only"))
        }finally{root.deleteRecursively()}
    }
}
