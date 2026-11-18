package com.msa.lola.roast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoastPolicyTest {
    @Test fun intervalIsTenMinutes() {
        assertEquals(600000L, RoastPolicy.INTERVAL_MS)
    }
    @Test fun messageIsOfflineAndDeterministic() {
        assertEquals(RoastPolicy.message(9, 7), RoastPolicy.message(9, 7))
        assertTrue(RoastPolicy.message(9, 0).contains("diploma"))
        assertTrue(RoastPolicy.message(0, 6).contains("launches"))
    }
    @Test(expected = IllegalArgumentException::class)
    fun negativeUsageRejected() { RoastPolicy.message(-1, 0) }
}
