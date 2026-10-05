package com.msa.lola.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationMemoryTest {
    @Test fun retainsRecentTurnsWithinBound() {
        val memory = ConversationMemory(maxTurns = 2)
        memory.remember("user", "one")
        memory.remember("assistant", "two")
        memory.remember("user", "three")
        assertEquals(listOf("two", "three"), memory.snapshot().map { it.content })
    }

    @Test fun buildsLocalContextWithoutExternalProviderOwnership() {
        val memory = ConversationMemory(maxTurns = 4)
        memory.remember("user", "first")
        memory.remember("assistant", "answer")
        val context = memory.contextFor("next")
        assertTrue(context.contains("first"))
        assertTrue(context.contains("answer"))
        assertTrue(context.endsWith("user: next"))
        assertFalse(context.contains("api_key", ignoreCase = true))
    }
}
