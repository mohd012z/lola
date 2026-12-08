package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NativePolicyTest {
    @Test fun contextIsConservativeAndProfileSpecific(){
        val detail=CompactPrompt.Profile.DETAIL
        assertEquals(4096,NativeContextPolicy.choose(detail,8192,500000000))
        assertEquals(2048,NativeContextPolicy.choose(detail,8192,3000000000))
        assertEquals(2048,NativeContextPolicy.choose(detail,null,500000000))
        assertEquals(1024,NativeContextPolicy.choose(detail,1024,500000000))
        assertEquals(2048,NativeContextPolicy.choose(CompactPrompt.Profile.TURBO,8192,500000000))
    }
    @Test fun exactArithmeticAndNoArbitraryEvaluation(){
        assertEquals("7 + 8 = 15 (local calculator)",ExactCalculator.answer("what is 7 + 8?"))
        assertEquals("12.5 * 4 = 50 (local calculator)",ExactCalculator.answer("/calc 12.5 * 4"))
        assertTrue(ExactCalculator.answer("/calc 1 / 3")!!.contains("rounded"))
        assertTrue(ExactCalculator.answer("/calc 1 / 0")!!.contains("undefined"))
        assertNull(ExactCalculator.answer("explain 7+8 and show Kotlin"))
        assertNull(ExactCalculator.answer("calculate 1+2*3"))
        assertTrue(ExactCalculator.answer("/calc import os")!!.startsWith("Calculator: use"))
    }
    @Test fun calculatorUsesNoProviderOrPlannerAndPreservesHistory(){
        val root=Files.createTempDirectory("lola-calculator").toFile()
        try{
            val providers=ProviderStore(File(root,"providers"))
            providers.save(Provider("stub","stub","https://example.invalid","","model",true))
            val sessions=ChatSessions(File(root,"chat"))
            val client=object:ChatClient(){override fun complete(p:Provider,messages:List<ChatMessage>):String=error("no network")}
            val r=ChatRunner(providers,sessions,client,{error("no planner")},{"system"},{""},{""},localAnswer={_,_,_->error("no GGUF")})
            r.run("/calc 7 + 8",true)
            val log=sessions.load(r.activeSession!!)
            assertEquals(2,log.size)
            assertEquals("7 + 8 = 15 (local calculator)",log.last().content)
            assertTrue(log.all{it.localOnly})
        }finally{root.deleteRecursively()}
    }
}
