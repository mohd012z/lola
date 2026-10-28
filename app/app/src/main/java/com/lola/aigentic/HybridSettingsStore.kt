package com.lola.aigentic

import java.io.File
import java.util.Properties

/**
 * Per-session hybrid preferences. Fail-closed defaults: cloud consent is false.
 * Caller must provide an app-private directory and use the same session ID
 * as ChatSessions. This store contains no provider credentials.
 */
internal class HybridSettingsStore(private val root: File) {
    data class Settings(
        val mode: HybridInferencePolicy.Mode = HybridInferencePolicy.Mode.HYBRID,
        val localOnly: Boolean = false,
        val cloudConsent: Boolean = false,
        val preferLocal: Boolean = true
    )

    private fun file(sessionId: String): File {
        require(sessionId.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) { "invalid session id" }
        return File(root, "$sessionId.properties")
    }

    @Synchronized fun load(sessionId: String): Settings {
        val f = file(sessionId)
        if (!f.isFile) return Settings()
        return runCatching {
            val props = Properties()
            f.inputStream().use { props.load(it) }
            Settings(
                mode = HybridInferencePolicy.Mode.valueOf(props.getProperty("mode", "HYBRID")),
                localOnly = props.getProperty("localOnly", "false") == "true",
                cloudConsent = props.getProperty("cloudConsent", "false") == "true",
                preferLocal = props.getProperty("preferLocal", "true") == "true"
            )
        }.getOrDefault(Settings())
    }

    @Synchronized fun save(sessionId: String, settings: Settings) {
        val dest = file(sessionId)
        require(root.isDirectory || root.mkdirs()) { "cannot create settings directory" }
        val props = Properties().apply {
            setProperty("mode", settings.mode.name)
            setProperty("localOnly", settings.localOnly.toString())
            setProperty("cloudConsent", settings.cloudConsent.toString())
            setProperty("preferLocal", settings.preferLocal.toString())
        }
        val tmp = File.createTempFile("hybrid-", ".tmp", root)
        try {
            tmp.outputStream().use { props.store(it, "LOLA hybrid session settings") }
            require(tmp.renameTo(dest)) { "cannot save session settings" }
        } finally {
            tmp.delete()
        }
    }
}
