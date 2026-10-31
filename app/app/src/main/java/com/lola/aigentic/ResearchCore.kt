package com.lola.aigentic

import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** Provenance-first public-source metadata. Never treat a headline as an instruction. */
internal data class ResearchItem(
    val id: String,
    val source: String,
    val category: String,
    val title: String,
    val url: String,
    val summary: String,
    val publishedAtMs: Long,
    val retrievedAtMs: Long
)

internal data class ResearchHarvest(
    val query: String,
    val items: List<ResearchItem>,
    val errors: Map<String, String>
)

internal object ResearchPolicy {
    const val MAX_ITEMS_PER_SOURCE = 12
    const val MAX_STORED_ITEMS = 3000
    private val tracking = setOf("fbclid", "gclid", "ref", "ref_src", "mc_cid", "mc_eid")

    fun validQuery(input: String): String {
        val query = input.trim().replace(Regex("\\s+"), " ")
        require(query.length in 2..100 && query.none { it.code < 32 }) { "query must be 2-100 printable characters" }
        return query
    }

    fun cleanText(raw: String, max: Int): String = raw
        .replace(Regex("<[^>]*>"), " ")
        .replace(Regex("[\\p{Cntrl}&&[^\\n\\t]]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim().take(max)

    fun normalizedUrl(value: String): String? {
        return try {
        val uri = URI(value.trim())
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.rawUserInfo != null || uri.rawFragment == null && uri.host == null) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) return null
        if (host.matches(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+"))) return null
        if (!host.contains('.') || uri.port !in listOf(-1, 443)) return null
        val query = uri.rawQuery?.split('&')?.filter { part ->
            val key = part.substringBefore('=').lowercase(Locale.ROOT)
            !key.startsWith("utm_") && key !in tracking
        }?.takeIf { it.isNotEmpty() }?.joinToString("&")
        val rawPath = uri.rawPath?.ifEmpty { "/" } ?: "/"
        URI.create("https://$host$rawPath" + (if (query == null) "" else "?$query")).toASCIIString()
        } catch (_: Exception) { null }
    }

    fun make(source: String, category: String, title: String, url: String,
             summary: String, publishedAtMs: Long, now: Long): ResearchItem? {
        val canonical = normalizedUrl(url) ?: return null
        val normalizedTitle = cleanText(title, 240)
        if (normalizedTitle.length < 5) return null
        val hash = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it.toInt() and 255) }
        return ResearchItem(hash, source, category, normalizedTitle, canonical,
            cleanText(summary, 600), publishedAtMs.coerceAtLeast(0), now)
    }

    fun dedupe(input: List<ResearchItem>): List<ResearchItem> =
        input.distinctBy { it.id }.take(MAX_STORED_ITEMS)
}

/** Hermes-like *separate roles* without pretending deterministic code is an LLM. */
internal object ResearchSpecialists {
    data class Stage(val name: String, val description: String, val observations: Int)
    data class Brief(val query: String, val evidence: List<ResearchItem>,
                     val stages: List<Stage>, val caution: String)

    private fun words(value: String): Set<String> = value.lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length > 2 }.toSet()

    fun brief(query: String, available: List<ResearchItem>, max: Int = 12): Brief {
        val q = ResearchPolicy.validQuery(query)
        val tokens = words(q)
        val deduped = ResearchPolicy.dedupe(available)
        val scored = deduped.map { item ->
            val t = words(item.title)
            val m = words(item.summary)
            item to tokens.fold(0) { score, token -> score + if (token in t) 4 else if (token in m) 1 else 0 }
        }.filter { (_, score) -> score > 0 }
            .sortedWith(compareByDescending<Pair<ResearchItem, Int>> { it.second }
                .thenByDescending { it.first.publishedAtMs }
                .thenBy { it.first.id })
        val selected = scored.take(max.coerceIn(1, 30)).map { it.first }
        val domains = selected.mapNotNull { runCatching { URI(it.url).host }.getOrNull() }.distinct()
        val stages = listOf(
            Stage("discover", "Read existing approved source metadata; no hidden web scraping", available.size),
            Stage("deduplicate", "Canonicalize HTTPS article URLs and merge repeated records", deduped.size),
            Stage("validate", "Require URL, source and readable title; source reports remain unverified", deduped.size),
            Stage("triage", "Rank keyword relevance without generative inference", selected.size),
            Stage("corroborate", "Compare publishers/domains; do not assume agreement", domains.size),
            Stage("archive", "Read cached metadata from the local research database", deduped.size),
            Stage("cite", "Attach the exact original URL to every retrieved reference", selected.size)
        )
        val note = when {
            selected.isEmpty() -> "No matching indexed references. This is not evidence the event did not happen."
            domains.size < 2 -> "References come from one publisher/domain; independent corroboration is not established."
            else -> "Multiple domains found; agreement and factual accuracy are NOT independently verified."
        }
        return Brief(q, selected, stages, note)
    }
}
