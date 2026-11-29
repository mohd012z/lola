package com.lola.aigentic

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Bounded, dependency-free preview of a document referenced by an agent tool.
 * Never reads the full input into memory; safe for large SAF document streams.
 */
internal object BoundedTextPreview {
    const val MAX_BYTES = 16_384
    const val MAX_CHARS = 4_000

    data class Result(val text: String, val truncated: Boolean, val bytesRead: Int)

    fun read(input: InputStream, limitBytes: Int = MAX_BYTES): Result {
        require(limitBytes in 1..MAX_BYTES) { "invalid preview limit" }
        val out = ByteArrayOutputStream(minOf(limitBytes, 4_096))
        val buf = ByteArray(4_096)
        var total = 0
        while (total < limitBytes) {
            val read = input.read(buf, 0, minOf(buf.size, limitBytes - total))
            if (read < 0) break
            if (read == 0) continue
            out.write(buf, 0, read)
            total += read
        }
        val bytes = out.toByteArray()
        val hasMore = total == limitBytes && input.read() != -1
        if (bytes.any { it == 0.toByte() }) {
            return Result("[binary content; text preview unavailable]", hasMore, total)
        }
        val decoded = bytes.toString(Charsets.UTF_8)
        return Result(decoded.take(MAX_CHARS), hasMore || decoded.length > MAX_CHARS, total)
    }
}
