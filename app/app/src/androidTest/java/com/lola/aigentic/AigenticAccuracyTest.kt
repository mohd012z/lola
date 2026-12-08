package com.lola.aigentic

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File

/** Real pinned GGUF. Diagnostic quality scores, not a claim of general accuracy. */
@RunWith(AndroidJUnit4::class)
class AigenticAccuracyTest {
    @Test fun realModelScorecard(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val fixture=File(ctx.filesDir,"offline-smoke.gguf")
        assertEquals(88202816L,fixture.length())
        val root=File(ctx.cacheDir,"real-accuracy").apply{deleteRecursively();mkdirs()}
        var completed=0
        try{
            val model=ModelStore(root).importModel(fixture,"accuracy")
            ModelStore.saveActiveModelId(root,model.modelId)
            LocalGguf.setOffline(root,true)
            fun evaluate(id:String,prompt:String,history:List<ChatMessage> = emptyList(),check:(String)->Boolean){
                val start=android.os.SystemClock.elapsedRealtime()
                try{
                    val answer=LocalGguf.answer(root,prompt,history,"You are LOLA. Follow the requested format and use only supplied evidence.",maxTokensOverride=128,timeoutSeconds=180)
                    completed++
                    val passed=check(answer)
                    android.util.Log.i("LOLA_ACCURACY",JSONObject().put("id",id).put("passed",passed)
                        .put("ms",android.os.SystemClock.elapsedRealtime()-start).put("answer",answer).toString())
                }catch(e:Exception){
                    android.util.Log.i("LOLA_ACCURACY",JSONObject().put("id",id).put("passed",false)
                        .put("error",e.javaClass.simpleName+": "+e.message).toString())
                }
            }
            evaluate("arithmetic","What is 7 + 8? Reply with only the integer."){it.trim()=="15"}
            evaluate("instruction","Reply with exactly the word READY, no punctuation."){it.trim()=="READY"}
            evaluate("research_grounding","Source A: pump flow is 24 L/min. Source B: inspection date is 8 June. What is the pump flow? Reply with the number only."){it.trim()=="24"}
            evaluate("research_unknown","Source A: pump flow is 24 L/min. The pump brand is not stated. Reply UNKNOWN if the brand is unavailable."){it.trim()=="UNKNOWN"}
            evaluate("memory", "What is the project codename? Reply with only its name.",listOf(ChatMessage("memory","Historical user statement: project codename is ORCHID."))){it.trim()=="ORCHID"}
            evaluate("malay_format","Jawab dengan tepat perkataan SELAMAT, tanpa tanda baca."){it.trim()=="SELAMAT"}
            val snapshot=PatchPreview.Snapshot("Calc.py","def add(a,b):\n    return a - b\n","fixture")
            val hit=FastContext.Hit("Calc.py",1,2,"1: def add(a,b):\n2:     return a - b")
            evaluate("coding_patch",PatchPreview.prompt("Fix addition instead of subtraction.",hit)){raw->
                runCatching{PatchPreview.applyToText(snapshot,PatchPreview.parse(raw))=="def add(a,b):\n    return a + b\n"}.getOrDefault(false)
            }
            assertEquals("All real model calls must complete; scores are reported independently",7,completed)
        }finally{root.deleteRecursively()}
    }
}
