package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class ResearchGroundingTest {
    private fun record(i: Int): ResearchItem =
        ResearchPolicy.make(
            "crossref", "research_metadata",
            "Aircraft safety publication number $i",
            "https://doi.org/10.1234/aircraft$i",
            "Publisher abstract metadata only. No full article.",
            0L, 1_790_000_000_000L
        )!!

    @Test fun promptIncludesOriginalSourceAndUntrustedInputWarning() {
        val prompt = ResearchGrounding.prompt("aircraft safety", listOf(record(1)))
        assertTrue(prompt.contains("[R1]"))
        assertTrue(prompt.contains("https://doi.org/10.1234/aircraft1"))
        assertTrue(prompt.contains("untrusted reference material"))
        assertTrue(prompt.contains("Do not invent"))
    }

    @Test fun limitsReferencesAndCharacters() {
        val result = ResearchGrounding.prompt("aircraft safety", (1..40).map(::record))
        assertTrue(result.length <= ResearchGrounding.MAX_PROMPT_CHARS)
        assertTrue(result.contains("[R8]"))
        assertFalse(result.contains("[R9]"))
    }

    @Test fun invalidTopicRejected() {
        assertTrue(runCatching { ResearchGrounding.prompt("x", listOf(record(1))) }.isFailure)
    }

    @Test fun duplicateReferencesAppearOnlyOnce() {
        val ref = record(1)
        val prompt = ResearchGrounding.prompt("aircraft safety", listOf(ref, ref, record(2)))
        assertEquals(1, Regex("\\[R1]").findAll(prompt).count())
        assertTrue(prompt.contains("[R2]"))
        assertFalse(prompt.contains("[R3]"))
    }
}
