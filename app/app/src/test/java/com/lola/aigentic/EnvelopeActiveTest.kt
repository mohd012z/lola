package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class EnvelopeActiveTest {

    private val small = 1_100_048_384L
    private val large = 5_000_000_000L

    @Test
    fun `active model scopes the local rungs`() {
        // both imported; active = the LARGE one -> L6 only, not L5
        val e = Envelope.build(
            Envelope.RUNTIME_ANDROID,
            mapOf("tiny" to small, "big" to large),
            hasNetwork = false,
            activeModelId = "big",
            nativeInferenceReady = true
        )
        assertTrue("L6" in e.reachableLevels)
        assertFalse("L5" in e.reachableLevels)
        assertEquals("big", e.activeModel)
        assertTrue(e.reasons.any { it.startsWith("binding: active model big") })
    }

    @Test
    fun `null active falls back to any imported with a reason`() {
        val e = Envelope.build(
            Envelope.RUNTIME_ANDROID,
            mapOf("tiny" to small, "big" to large),
            hasNetwork = false,
            activeModelId = null,
            nativeInferenceReady = true
        )
        assertTrue("L5" in e.reachableLevels)
        assertTrue("L6" in e.reachableLevels)
        assertNull(e.activeModel)
        assertTrue(e.reasons.any { it.startsWith("binding: fallback") })
    }

    @Test
    fun `unknown active id degrades to fallback not crash`() {
        val e = Envelope.build(
            Envelope.RUNTIME_ANDROID,
            mapOf("tiny" to small),
            hasNetwork = false,
            activeModelId = "ghost",
            nativeInferenceReady = true
        )
        assertTrue("L5" in e.reachableLevels)
        assertNull(e.activeModel)
        assertTrue(e.reasons.any { it.startsWith("binding: fallback") })
    }

    @Test
    fun `active model json field present`() {
        val e = Envelope.build(
            Envelope.RUNTIME_ANDROID,
            mapOf("tiny" to small),
            hasNetwork = false,
            activeModelId = "tiny"
        ).toJson()
        assertTrue(e.contains("\"active_model\":\"tiny\""))
        val none = Envelope.build(Envelope.RUNTIME_ANDROID, emptyMap(), hasNetwork = false).toJson()
        assertTrue(none.contains("\"active_model\":null"))
    }

    @Test
    fun `active small model still yields L5 and reason cites count one`() {
        val e = Envelope.build(
            Envelope.RUNTIME_ANDROID,
            mapOf("tiny" to small, "big" to large),
            hasNetwork = false,
            activeModelId = "tiny",
            nativeInferenceReady = true
        )
        assertTrue("L5" in e.reachableLevels)
        assertFalse("L6" in e.reachableLevels)
        assertTrue(e.reasons.any { it == "L5 available: 1 small GGUF imported" })
        assertTrue(e.reasons.any { it == "L6 excluded: no large (>=2B) GGUF imported" })
    }

    @Test
    fun `selected stored model does not bypass the native adapter gate`() {
        val e = Envelope.build(
            Envelope.RUNTIME_ANDROID,
            mapOf("tiny" to small),
            hasNetwork = false,
            activeModelId = "tiny"
        )
        assertFalse("L5" in e.reachableLevels)
        assertFalse(e.nativeInferenceReady)
        assertTrue(e.reasons.any { it.contains("no executable local inference adapter") })
    }
}
