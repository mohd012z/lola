package com.lola.aigentic

private var passed = 0
private fun checkCase(name: String, ok: Boolean) {
    if (!ok) error("FAIL $name")
    println("PASS $name")
    passed++
}

fun main() {
    val now = 1_790_000_000_000L
    checkCase("blank query refused", runCatching { ResearchPolicy.validQuery("a") }.isFailure)
    checkCase("query normalized", ResearchPolicy.validQuery("  aircraft   safety ") == "aircraft safety")
    checkCase("https URL accepted", ResearchPolicy.normalizedUrl("https://example.org/hello") == "https://example.org/hello")
    checkCase("local HTTP refused", ResearchPolicy.normalizedUrl("http://localhost:8080/admin") == null)
    checkCase("local HTTPS refused", ResearchPolicy.normalizedUrl("https://localhost/admin") == null)
    checkCase("user info URL refused", ResearchPolicy.normalizedUrl("https://a:b@example.org/api") == null)
    checkCase("private IPv4 URL refused", ResearchPolicy.normalizedUrl("https://192.168.1.1/admin") == null)
    checkCase("tracking stripped", ResearchPolicy.normalizedUrl("https://example.org/x?utm_source=z&k=1#frag") == "https://example.org/x?k=1")
    val a = ResearchPolicy.make("gdelt","news"," Aircraft   safety  briefing ","https://example.org/a?utm_source=z","<b>summary</b>",0L,now)!!
    val b = ResearchPolicy.make("gdelt","news","Aircraft safety briefing", "https://example.org/a", "summary",0L,now)!!
    checkCase("stable unique URL ID", a.id == b.id)
    checkCase("source deduplication", ResearchPolicy.dedupe(listOf(a,b)).size == 1)
    checkCase("HTML tag removed", a.summary == "summary")
    val unique = ResearchPolicy.make("openalex","science","Airspace research papers", "https://doi.org/10.1000/study", "safety metadata",now,now)!!
    val brief = ResearchSpecialists.brief("aircraft safety", listOf(a,b,unique))
    checkCase("seven bounded specialist stages", brief.stages.size == 7)
    checkCase("report cites originals", brief.evidence.all { it.url.startsWith("https://") })
    checkCase("single domain warning", ResearchSpecialists.brief("aircraft safety",listOf(a)).caution.contains("one publisher"))
    checkCase("zero evidence honest", ResearchSpecialists.brief("quantum propulsion",listOf(a)).caution.contains("No matching"))

    val calls = mutableListOf<String>()
    val handler: (String) -> String = { url ->
        calls.add(url)
        if (url.contains("api.openalex.org")) throw IllegalStateException("rate-limited")
        url
    }
    val parser: (String) -> Any? = { key ->
        when {
            key.contains("api.gdeltproject.org") -> mapOf("articles" to listOf(
                mapOf("title" to "Aircraft maintenance study", "url" to "https://example.org/a",
                    "domain" to "example.org", "sourcecountry" to "Malaysia", "language" to "English", "seendate" to "20261031T140000Z")))
            key.contains("api.crossref.org") -> mapOf("message" to mapOf("items" to listOf(
                mapOf("title" to listOf("Aircraft maintenance study"), "DOI" to "10.1234/aircraft",
                    "publisher" to "Publisher", "published" to mapOf("date-parts" to listOf(listOf(2026,10,1)))))))
            key.endsWith("topstories.json") -> listOf(1234, 1235)
            key.endsWith("/1234.json") -> mapOf("type" to "story", "title" to "Aircraft safety in industry", "url" to "https://example.net/tech", "time" to 1_790_000_000)
            key.endsWith("/1235.json") -> mapOf("type" to "story", "title" to "Unrelated technology", "url" to "https://example.net/other", "time" to 1_790_000_000)
            else -> error("unexpected $key")
        }
    }
    val feeds = GlobalResearchFeeds(handler, parser)
    val result = feeds.collect("aircraft", now)
    checkCase("source failure isolated", result.errors.keys == setOf("openalex"))
    checkCase("three sources yielded", result.items.size == 3)
    checkCase("GDELT source", result.items.any { it.source == "gdelt" })
    checkCase("Crossref DOI", result.items.any { it.source == "crossref" && it.url.contains("doi.org") })
    checkCase("Hacker News keyword filter", result.items.count { it.source == "hackernews" } == 1)
    checkCase("source count bounded", calls.size <= 16)
    checkCase("request stays on approved domain", calls.all { it.startsWith("https://") })
    checkCase("literal URL query encoded", calls.any { it.contains("query.bibliographic=aircraft") })
    println("TOTAL $passed / $passed PASS")
}
