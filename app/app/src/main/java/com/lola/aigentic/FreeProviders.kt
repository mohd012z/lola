package com.lola.aigentic

/** Fixed official endpoints only; no paid model fallback. Account free-plan status
 * must be checked by the owner because ordinary API keys do not prove billing tier. */
object FreeProviders {
    const val AUTO_ID = "auto-free"
    val virtual = Provider(AUTO_ID, "AUTO · Free providers", "https://invalid.invalid", "", "free-only", true, "auto-free")
    val ids = listOf("groq", "gemini", "cloudflare", "openrouter")
    fun preset(id: String, key: String, account: String = ""): Provider {
        require(key.isNotBlank() && key.length <= 4096 && key.none { it.isWhitespace() || it.isISOControl() })
        val (name, base, model) = when (id) {
            "groq" -> Triple("Groq", "https://api.groq.com/openai/v1", "openai/gpt-oss-20b")
            "gemini" -> Triple("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.1-flash-lite")
            "openrouter" -> Triple("OpenRouter Free", "https://openrouter.ai/api/v1", "openrouter/free")
            "cloudflare" -> {
                require(account.matches(Regex("[0-9a-fA-F]{32}"))) { "Cloudflare account ID must be 32 hex characters" }
                Triple("Cloudflare Workers AI", "https://api.cloudflare.com/client/v4/accounts/$account/ai/v1", "@cf/meta/llama-3.1-8b-instruct-awq")
            }
            else -> error("Unsupported free provider")
        }
        return Provider(id, name, base, key, model, true, "official-free")
    }
}

/** No automatic retry on the same provider; cooldown survives across calls in this process.
 * Only the fixed presets returned by the credential repository are eligible. */
class FreeFailoverClient(
    private val candidates: () -> List<Provider>,
    private val transport: ChatClient = ChatClient(),
    private val now: () -> Long = System::currentTimeMillis
) : ChatClient() {
    private val cooldown = mutableMapOf<String, Long>()
    @Volatile var lastRoute = "Not used"
        private set
    @Synchronized fun clearCooldown(id: String) { cooldown.remove(id) }
    @Synchronized override fun complete(p: Provider, messages: List<ChatMessage>): String {
        if (p.id != FreeProviders.AUTO_ID) return transport.complete(p, messages)
        val failures = mutableListOf<String>()
        val list = candidates().filter { it.format == "official-free" && it.id in FreeProviders.ids }
            .sortedBy { FreeProviders.ids.indexOf(it.id) }
        for (candidate in list) {
            if ((cooldown[candidate.id] ?: 0L) > now()) {
                failures += candidate.name + ": cooldown"
                continue
            }
            try {
                val answer = transport.complete(candidate, messages)
                if (answer.isBlank()) throw ChatClient.ChatError("Empty response")
                lastRoute = candidate.name + " / " + candidate.model
                return answer
            } catch (e: ChatClient.ChatError) {
                val code = e.httpStatus
                val seconds = when (code) {
                    401, 402, 403, 404 -> 3600L
                    429 -> (e.retryAfterSeconds ?: 300L).coerceIn(1L, 86400L)
                    else -> 60L
                }
                cooldown[candidate.id] = now() + seconds * 1000
                failures += candidate.name + ": " + (code?.let { "HTTP $it" } ?: "request failed")
            }
        }
        lastRoute = "No free provider available"
        throw ChatClient.ChatError(if (failures.isEmpty()) "AUTO: configure a free account in Plugins"
            else "AUTO: " + failures.joinToString("; "))
    }
}
