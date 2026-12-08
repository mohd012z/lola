package com.lola.aigentic

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/** Public HF model downloads. No credentials, no automatic redirects. */
object HfDownloadPolicy {
    private val hosts = setOf(
        "huggingface.co", "cdn-lfs.huggingface.co", "cdn-lfs-us-1.hf.co",
        "cdn-lfs-eu-1.hf.co", "cas-bridge.xethub.hf.co", "cas-bridge.xethub-eu.hf.co",
        "cas-server.xethub.hf.co", "cas-server.xethub-eu.hf.co",
        "transfer.xethub.hf.co", "transfer.xethub-eu.hf.co",
        "us.aws.cdn.hf.co", "us.gcp.cdn.hf.co"
    )
    private val redirects = setOf(301, 302, 303, 307, 308)
    const val MAX_REDIRECTS = 5
    fun validate(raw: String): URI {
        require(raw.length <= 32768) { "Model URL too long" }
        val u = URI(raw)
        require(u.scheme.equals("https", true) && u.host?.lowercase(Locale.ROOT) in hosts &&
            u.rawUserInfo == null && u.rawFragment == null && (u.port == -1 || u.port == 443)) {
            "Untrusted model download destination"
        }
        return u
    }
    fun next(current: URI, location: String?): URI {
        require(!location.isNullOrBlank() && location.length <= 32768) { "Invalid model redirect" }
        return validate(current.resolve(URI(location)).toString())
    }
    fun open(raw: String, connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }): HttpURLConnection {
        var current = validate(raw)
        require(current.host.equals("huggingface.co", true)) { "Start downloads at Hugging Face Hub" }
        val visited = HashSet<String>()
        repeat(MAX_REDIRECTS + 1) { hop ->
            require(visited.add(current.toASCIIString())) { "Model redirect loop" }
            val c = connect(current.toURL())
            var handoff = false
            try {
                c.requestMethod = "GET"
                c.connectTimeout = 20_000
                c.readTimeout = 60_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("Accept-Encoding", "identity")
                if (c.responseCode !in redirects) {
                    handoff = true
                    return c
                }
                require(hop < MAX_REDIRECTS) { "Too many model redirects" }
                val locations = c.headerFields.entries.filter { it.key?.equals("Location", true) == true }.flatMap { it.value }
                require(locations.size == 1) { "Ambiguous model redirect" }
                current = next(current, locations.single())
            } finally { if (!handoff) c.disconnect() }
        }
        error("Too many model redirects")
    }
}
