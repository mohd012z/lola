package com.msa.lola.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalProviderTest {
    @Test fun unavailableProviderNeverClaimsReady() {
        val provider = UnavailableExternalProvider("chatgpt")
        assertFalse(provider.isReady())
    }

    @Test fun providerRequestKeepsLolaContextExplicit() {
        val request = ExternalBrainRequest(
            prompt = "cross-check this answer",
            context = "user: original question\nassistant: local answer"
        )
        assertTrue(request.context.contains("local answer"))
        assertEquals("cross-check this answer", request.prompt)
    }

    @Test(expected = IllegalStateException::class)
    fun unavailableProviderFailsClosed() {
        UnavailableExternalProvider("chatgpt").complete(
            ExternalBrainRequest("hello", "user: hello")
        )
    }
}
