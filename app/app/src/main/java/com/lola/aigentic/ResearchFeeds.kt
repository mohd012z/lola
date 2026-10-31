package com.lola.aigentic

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Fixed provider allowlist prevents arbitrary URLs from becoming network tools. */
internal object ResearchHttp {
    private val hosts = setOf("api.gdeltproject.org", "api.crossref.org",
        "api.openalex.org", "hacker-news.firebaseio.com")
    const val MAX_RESPONSE_BYTES = 600_000

    fun get(url: String): String {
        val u = URI(url)
        require(u.scheme == "https" && u.host in hosts && u.port == -1 &&
            u.rawUserInfo == null && u.rawFragment == null) { "unapproved source endpoint" }
        val connection = u.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 12_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", "LOLA-Aigentic-Research/0.1 (manual metadata fetch; github.com/mohd012z/lola)")
        try {
            val status = connection.responseCode
            require(status == 200) { if (status == 429) "source rate limited" else "source HTTP $status" }
            val bytes = ByteArrayOutputStream(16_384)
            connection.inputStream.use { input ->
                val buffer = ByteArray(8_192)
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    if (size == 0) continue
                    require(bytes.size() + size <= MAX_RESPONSE_BYTES) { "source response exceeds limit" }
                    bytes.write(buffer, 0, size)
                }
            }
            return bytes.toString(Charsets.UTF_8.name())
        } finally { connection.disconnect() }
    }
}

/** Public, read-only API adapters. Parse metadata only, not copyrighted articles. */
internal class GlobalResearchFeeds(
    private val fetch: (String) -> String,
    private val decode: (String) -> Any?
) {
    private fun root(url: String): Map<*, *> = decode(fetch(url)) as? Map<*, *>
        ?: throw IllegalArgumentException("invalid source JSON")
    private fun map(x: Any?): Map<*, *>? = x as? Map<*, *>
    private fun array(x: Any?): List<*> = x as? List<*> ?: emptyList<Any?>()
    private fun str(obj: Map<*, *>, key: String): String = obj[key] as? String ?: ""
    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun safeQuery(query: String) = ResearchPolicy.validQuery(query)

    private fun date(date: String): Long {
        val patterns = listOf("yyyy-MM-dd", "yyyyMMdd'T'HHmmss'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")
        for (p in patterns) {
            val d = runCatching {
                SimpleDateFormat(p, Locale.ROOT).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(date)?.time
            }.getOrNull()
            if (d != null) return d
        }
        return 0L
    }

    private fun article(source: String, category: String, title: String, link: String,
                        summary: String, published: Long, now: Long) =
        ResearchPolicy.make(source, category, title, link, summary, published, now)

    fun gdelt(query: String, now: Long): List<ResearchItem> {
        val url = "https://api.gdeltproject.org/api/v2/doc/doc?query=" +
            encode(safeQuery(query)) + "&mode=artlist&maxrecords=12&format=json&timespan=7d"
        val articles = array(root(url)["articles"])
        return articles.take(ResearchPolicy.MAX_ITEMS_PER_SOURCE).mapNotNull { obj ->
            val x = map(obj) ?: return@mapNotNull null
            article("gdelt", "global_news", str(x, "title"), str(x, "url"),
                "publisher: ${str(x, "domain")}; country: ${str(x, "sourcecountry")}; language: ${str(x, "language")}",
                date(str(x, "seendate")), now)
        }
    }

    fun crossref(query: String, now: Long): List<ResearchItem> {
        val url = "https://api.crossref.org/works?rows=12&query.bibliographic=" + encode(safeQuery(query))
        val msg = map(root(url)["message"]) ?: return emptyList()
        return array(msg["items"]).take(ResearchPolicy.MAX_ITEMS_PER_SOURCE).mapNotNull { obj ->
            val x = map(obj) ?: return@mapNotNull null
            val title = array(x["title"]).firstOrNull() as? String ?: return@mapNotNull null
            val doi = str(x, "DOI")
            val link = if (doi.isNotEmpty()) "https://doi.org/${encodeDoi(doi)}" else str(x, "URL")
            val issued = map(x["published"]) ?: map(x["issued"])
            val year = array(array(issued?.get("date-parts")).firstOrNull()).firstOrNull()
            val yearMs = (year as? Number)?.toInt()?.takeIf { it in 1500..2500 }?.let { date("$it-01-01") } ?: 0L
            article("crossref", "research_metadata", title, link,
                "DOI: $doi; publisher: ${str(x, "publisher")}", yearMs, now)
        }
    }

    private fun encodeDoi(doi: String): String = doi.trim().replace(" ", "%20")

    fun openAlex(query: String, now: Long): List<ResearchItem> {
        val url = "https://api.openalex.org/works?per_page=12&search=" + encode(safeQuery(query))
        return array(root(url)["results"]).take(ResearchPolicy.MAX_ITEMS_PER_SOURCE).mapNotNull { obj ->
            val x = map(obj) ?: return@mapNotNull null
            val title = str(x, "display_name").ifBlank { str(x, "title") }
            val doi = str(x, "doi")
            val link = doi.ifBlank { str(x, "id") }
            val year = str(x, "publication_date")
            article("openalex", "research_metadata", title, link,
                "OpenAlex scholarly metadata; year: ${x["publication_year"] ?: "unknown"}", date(year), now)
        }
    }

    fun hackerNews(query: String, now: Long): List<ResearchItem> {
        val wordTokens = safeQuery(query).lowercase(Locale.ROOT).split(Regex("\\s+"))
        val listUrl = "https://hacker-news.firebaseio.com/v0/topstories.json"
        val top = array(decode(fetch(listUrl))).take(12).mapNotNull { (it as? Number)?.toLong() }
        val results = mutableListOf<ResearchItem>()
        for (id in top) {
            // Bounded to at most twelve item fetches; HN has no query endpoint.
            val obj = map(decode(fetch("https://hacker-news.firebaseio.com/v0/item/$id.json"))) ?: continue
            if (str(obj, "type") != "story" || obj["deleted"] == true || obj["dead"] == true) continue
            val title = str(obj, "title")
            if (wordTokens.none { title.lowercase(Locale.ROOT).contains(it) }) continue
            val link = str(obj, "url").ifBlank { "https://news.ycombinator.com/item?id=$id" }
            val item = article("hackernews", "technology_discussion", title, link,
                "Hacker News discussion metadata; score: ${obj["score"] ?: "unknown"}",
                ((obj["time"] as? Number)?.toLong() ?: 0L) * 1000L, now)
            if (item != null) results.add(item)
        }
        return results.take(ResearchPolicy.MAX_ITEMS_PER_SOURCE)
    }

    fun collect(query: String, now: Long = System.currentTimeMillis()): ResearchHarvest {
        val q = safeQuery(query)
        val items = ArrayList<ResearchItem>()
        val errors = linkedMapOf<String, String>()
        // A failing/rate-limited provider never prevents other sources being used.
        val providers: List<Pair<String, () -> List<ResearchItem>>> = listOf(
            "gdelt" to { gdelt(q, now) },
            "crossref" to { crossref(q, now) },
            "openalex" to { openAlex(q, now) },
            "hackernews" to { hackerNews(q, now) }
        )
        for ((id, action) in providers) {
            try { items.addAll(action()) }
            catch (e: Exception) { errors[id] = e.message?.take(120) ?: "unavailable" }
        }
        return ResearchHarvest(q, ResearchPolicy.dedupe(items), errors)
    }
}
