package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class LocalInferenceTest {
    @Test fun unavailableRuntimeFailsClosed() {
        assertFalse(UnavailableLocalInference.isReady())
        try {
            UnavailableLocalInference.generate("hello")
            fail("Unavailable runtime must not generate")
        } catch (expected: LocalInferenceUnavailable) {
            assertTrue(expected.message!!.contains("No verified on-device"))
        }
    }

    @Test fun readyRuntimeContractAcceptsLocalResponse() {
        val runtime = object : LocalInference {
            override fun isReady() = true
            override fun generate(prompt: String) = "local: $prompt"
        }
        assertTrue(runtime.isReady())
        assertEquals("local: hello", runtime.generate("hello"))
    }
}
