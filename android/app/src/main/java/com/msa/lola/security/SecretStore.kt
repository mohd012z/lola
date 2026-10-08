package com.msa.lola.security

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/**
 * P19B — credential persistence (the "Secret" half of the two-store split).
 *
 * Each provider token is encrypted with the [KeystoreCipher] envelope and
 * stored app-private. The token string itself is NEVER written in plaintext
 * to disk, to DataStore, or to logs. Layout:
 *
 *   line 1: "LOLA-SECRETS-V1"
 *   line n: <url-encoded provider id> <space> <base64 envelope>
 *
 * Fail-closed: an unreadable/corrupt store yields empty lookups for the
 * affected entry (never a wrong token, never a crash on read).
 */
class SecretStore(
    file: File,
    private val cipher: KeystoreCipher,
) {
    companion object {
        const val FILE_MAGIC = "LOLA-SECRETS-V1"

        /** Default app-private location: <filesDir>/lola_secrets_v1. */
        fun defaultFile(filesDir: File): File = File(filesDir, "lola_secrets_v1")
    }

    private val file: File = file
    private val store = LinkedHashMap<String, ByteArray>()

    init {
        load()
    }

    private fun load() {
        store.clear()
        if (!file.exists()) return
        file.readLines().forEachIndexed { idx, line ->
            if (idx == 0) {
                if (line != FILE_MAGIC) file.delete()
                return@forEachIndexed
            }
            val sep = line.indexOf(' ')
            if (sep <= 0) return@forEachIndexed
            val id = URLDecoder.decode(line.substring(0, sep), "UTF-8")
            val b64 = line.substring(sep + 1)
            val env = runCatching { Base64.getDecoder().decode(b64) }.getOrNull() ?: return@forEachIndexed
            store[id] = env
        }
    }

    private fun persist() {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.bufferedWriter().use { w ->
            w.write(FILE_MAGIC)
            w.newLine()
            store.forEach { (id, env) ->
                w.write(URLEncoder.encode(id, "UTF-8"))
                w.write(' ')
                w.write(Base64.getEncoder().encodeToString(env))
                w.newLine()
            }
        }
        if (!tmp.renameTo(file)) {
            // rename can fail across filesystems; fall back to move-by-copy
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    @Synchronized
    fun put(providerId: String, token: String) {
        require(providerId.isNotBlank()) { "providerId must not be blank" }
        require(token.isNotBlank()) { "token must not be blank" }
        store[providerId] = cipher.encrypt(token.toByteArray(Charsets.UTF_8))
        persist()
    }

    @Synchronized
    fun get(providerId: String): String? {
        val env = store[providerId] ?: return null
        return runCatching {
            String(cipher.decrypt(env), Charsets.UTF_8)
        }.getOrNull()
    }

    @Synchronized
    fun delete(providerId: String) {
        if (store.remove(providerId) != null) persist()
    }

    @Synchronized
    fun ids(): List<String> = store.keys.toList()
}
