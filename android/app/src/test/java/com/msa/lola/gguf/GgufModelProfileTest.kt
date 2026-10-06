package com.msa.lola.gguf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GgufModelProfileTest {
    @Test fun extractsModelIdentityAndRuntimeHints() {
        val values = mapOf<String, Any>(
            "general.name" to "LOLA Tiny",
            "general.architecture" to "qwen2",
            "tokenizer.ggml.model" to "gpt2",
            "tokenizer.chat_template" to "{{ bos_token }}{{ messages }}",
            "qwen2.context_length" to 32768L,
            "general.alignment" to 64L
        )

        val profile = GgufModelProfile.from(values)

        assertEquals("LOLA Tiny", profile.name)
        assertEquals("qwen2", profile.architecture)
        assertEquals("gpt2", profile.tokenizerModel)
        assertEquals("{{ bos_token }}{{ messages }}", profile.chatTemplate)
        assertEquals(32768L, profile.contextLength)
        assertEquals(64L, profile.alignment)
    }

    @Test fun usesArchitectureScopedContextKeyAndSafeDefaults() {
        val profile = GgufModelProfile.from(mapOf("general.architecture" to "llama"))

        assertEquals("llama", profile.architecture)
        assertNull(profile.contextLength)
        assertEquals(32L, profile.alignment)
    }
}
