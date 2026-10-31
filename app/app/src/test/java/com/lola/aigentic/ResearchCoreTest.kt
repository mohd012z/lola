package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class ResearchCoreTest {
    @Test fun rejectsLocalAndUnapprovedURLs() {
        for (u in listOf(
            "file:///etc/passwd", "http://127.0.0.1:8080/",
            "https://localhost/admin", "https://192.168.0.10/",
            "https://user:secret@example.org/data",
            "https://example.org:8443/admin"
        )) assertNull(u, ResearchPolicy.normalizedUrl(u))
    }

    @Test fun dedupesCanonicalLinksAcrossSourceFeeds() {
        val now = 1_790_000_000_000L
        val original = ResearchPolicy.make("gdelt", "news", "Aircraft safety update",
            "https://example.org/article?utm_source=feed", "original", now, now)!!
        val duplicate = ResearchPolicy.make("crossref", "research", "Aircraft safety update",
            "https://example.org/article", "duplicate", now, now)!!
        assertEquals(original.id, duplicate.id)
        assertEquals(1, ResearchPolicy.dedupe(listOf(original, duplicate)).size)
    }

    @Test fun exposesSevenEvidenceOnlySpecialists() {
        val item = ResearchPolicy.make("gdelt", "news", "Aircraft technical research",
            "https://example.org/technical", "metadata", 0L, 100L)!!
        val brief = ResearchSpecialists.brief("aircraft", listOf(item))
        assertEquals(7, brief.stages.size)
        assertEquals(1, brief.evidence.size)
        assertTrue(brief.caution.contains("one publisher"))
    }

    @Test fun failedSourceDoesNotDisableOtherFeeds() {
        val urls = mutableListOf<String>()
        val feeds = GlobalResearchFeeds(
            fetch = { url ->
                urls.add(url)
                if (url.contains("api.openalex.org")) throw IllegalStateException("429 simulated")
                url
            },
            decode = { key ->
                when {
                    key.contains("api.gdeltproject.org") -> mapOf("articles" to listOf(
                        mapOf("title" to "Global aircraft safety briefing",
                            "url" to "https://example.org/story", "seendate" to "20261031T140000Z")))
                    key.contains("api.crossref.org") -> mapOf("message" to mapOf("items" to emptyList<Any>()))
                    key.endsWith("topstories.json") -> emptyList<Any>()
                    else -> emptyMap<String, String>()
                }
            }
        )
        val result = feeds.collect("aircraft", 1000L)
        assertEquals(1, result.items.size)
        assertTrue(result.errors.containsKey("openalex"))
        assertEquals(4, urls.size)
    }
}
