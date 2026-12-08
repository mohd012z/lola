package com.msa.lola.cloud

/** No built-in cloud provider. Retain the legacy-provider exclusion and HTTPS filter. */
object ProviderEntryPolicy {
    fun allowed(id: String, baseUrl: String): Boolean {
        if (id.isBlank() || id.trim().equals("minda", ignoreCase = true)) return false
        val uri = runCatching { java.net.URI(baseUrl) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(java.util.Locale.ROOT)?.trimEnd('.') ?: return false
        return uri.scheme == "https" && uri.userInfo == null &&
            host != "minda.cyberaman.my" && !host.endsWith(".minda.cyberaman.my")
    }
}
