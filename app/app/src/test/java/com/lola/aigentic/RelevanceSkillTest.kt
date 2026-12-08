package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RelevanceSkillTest {
    private fun blob(vararg local:Int):ByteArray {
        require(local.size%2==0)
        val b=ByteBuffer.allocate(8+local.size*12).order(ByteOrder.nativeOrder())
        b.putInt(local.size/2).putInt(2)
        local.forEach{b.putInt(it).putInt(100).putInt(10)}
        return b.array()
    }
    @Test fun relevanceBeatsRecencyAndCapsRepetition(){
        assertTrue(FtsRelevance.rank(blob(1,0,0,1),1)>FtsRelevance.rank(blob(10,0,0,0),100))
        assertTrue(FtsRelevance.rank(blob(1,0),1)>FtsRelevance.rank(blob(0,50),100))
        assertTrue(FtsRelevance.rank(blob(1,0),2)>FtsRelevance.rank(blob(1,0),1))
        assertTrue(runCatching{FtsRelevance.rank(ByteArray(8),1)}.isFailure)
    }
    @Test fun learningCandidatesRequireObservedCountsAndNeverAssertSuccess(){
        assertTrue(SkillCandidatePolicy.suggest(0,0).isEmpty())
        assertEquals(1,SkillCandidatePolicy.suggest(1,0).size)
        val candidates=SkillCandidatePolicy.suggest(1,1)
        assertEquals(2,candidates.size)
        assertTrue(candidates.all{it.instruction.length<=220})
        assertTrue(candidates.last().evidence.contains("not established"))
        assertTrue(runCatching{SkillCandidatePolicy.suggest(-1,0)}.isFailure)
    }
}
