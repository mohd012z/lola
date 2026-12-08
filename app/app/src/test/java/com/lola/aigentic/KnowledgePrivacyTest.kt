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
