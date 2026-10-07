package com.lola.aigentic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvelopeTest {
    private val tiny = mapOf("tinyllama" to 1_100_000_000L)
    private val big = mapOf("qwen7b" to 7_600_000_000L)

    @Test
    fun sameKernelAcrossRuntimes() {
        val a = Envelope.build(Envelope.RUNTIME_ANDROID, tiny, hasNetwork = false)
        val w = Envelope.build(Envelope.RUNTIME_WEB, emptyMap(), hasNetwork = true)
        val h = Envelope.build(Envelope.RUNTIME_DESKTOP, tiny + big, hasNetwork = true)
        for (e in listOf(a, w, h)) {
            assertEquals(Envelope.PROTOCOL_VERSION, e.protocol)
            assertEquals(Envelope.MEMORY_MODEL, e.memoryModel)
            assertEquals(Envelope.EVIDENCE_CLASSES, e.evidenceClasses)
        }
    }

    @Test
    fun androidOfflineIsBaseOnly() {
        val e = Envelope.build(Envelope.RUNTIME_ANDROID, emptyMap(), hasNetwork = false)
        assertEquals(listOf("L0", "L1", "L2", "L3", "L4", "L8"), e.reachableLevels)
        assertTrue(setOf("L5", "L6", "L7").all { it in e.excluded })
        assertTrue(e.tiers.isEmpty())
    }

    @Test
    fun smallGgufUnlocksL5Only() {
        val e = Envelope.build(Envelope.RUNTIME_ANDROID, tiny, hasNetwork = false)
        assertTrue("L5" in e.reachableLevels)
        assertFalse("L6" in e.reachableLevels)
        assertTrue("tiny_local" in e.tierNames)
        assertFalse("large_local" in e.tierNames)
    }

    @Test
    fun largeGgufUnlocksL6NotL5() {
        val e = Envelope.build(Envelope.RUNTIME_ANDROID, big, hasNetwork = false)
        assertTrue("L6" in e.reachableLevels)
        assertFalse("L5" in e.reachableLevels)
    }

    @Test
    fun unknownParamsTreatedAsSmall() {
        val e = Envelope.build(Envelope.RUNTIME_ANDROID, mapOf("mystery" to null), hasNetwork = false)
        assertTrue("L5" in e.reachableLevels)
    }

    @Test
    fun networkAddsL7() {
        assertTrue("L7" in Envelope.build(Envelope.RUNTIME_ANDROID, tiny, hasNetwork = true).reachableLevels)
        assertFalse("L7" in Envelope.build(Envelope.RUNTIME_WEB, emptyMap(), hasNetwork = false).reachableLevels)
    }

    @Test
    fun heavyReachesEverything() {
        val e = Envelope.build(Envelope.RUNTIME_DESKTOP, tiny + big, hasNetwork = true)
        assertEquals(listOf("L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8"), e.reachableLevels)
    }

    @Test
    fun noHumanExcludesL8() {
        val e = Envelope.build(Envelope.RUNTIME_ANDROID, emptyMap(), hasNetwork = false, humanAvailable = false)
        assertFalse("L8" in e.reachableLevels)
        assertTrue("L8" in e.excluded)
    }

    @Test
    fun costRanksDistinctAndOrdered() {
        val e = Envelope.build(Envelope.RUNTIME_DESKTOP, tiny + big, hasNetwork = true)
        assertEquals(listOf(1, 2, 3), e.tiers.map { it.costRank })
    }

    @Test
    fun envelopeJsonShape() {
        val j = Envelope.build(Envelope.RUNTIME_ANDROID, tiny, hasNetwork = false).toJson()
        assertTrue(j.contains("\"runtime\":\"android\""))
        assertTrue(j.contains("\"reachable_levels\":[\"L0\",\"L1\",\"L2\",\"L3\",\"L4\",\"L5\",\"L8\"]"))
        assertTrue(j.contains("\"local_model_count\":1"))
        assertTrue(j.contains("\"protocol\":\"lola-kernel/v1\""))
    }
}
