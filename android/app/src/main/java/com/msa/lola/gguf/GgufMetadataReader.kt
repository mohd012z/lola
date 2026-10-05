package com.msa.lola.gguf

import java.io.InputStream

data class GgufMetadataResult(
    val valid: Boolean,
    val values: Map<String, Any> = emptyMap(),
    val error: String? = null
)

/** Read-only, bounded GGUF v3 KV reader for safe Android-side model inspection. */
class GgufMetadataReader(
    private val maxStringBytes: Int = 16 * 1024 * 1024,
    private val maxMetadataEntries: Long = 1_000_000
) {
    init {
        require(maxStringBytes > 0)
        require(maxMetadataEntries > 0)
    }

    fun read(input: InputStream): GgufMetadataResult {
        return try {
            val magic = readExactly(input, 4)?.toString(Charsets.US_ASCII)
                ?: return invalid("Truncated GGUF magic")
            if (magic != "GGUF") return invalid("Invalid GGUF magic")

            val version = readU32(input) ?: return invalid("Truncated GGUF version")
            if (version != 3L) return invalid("Unsupported GGUF version: $version")
            readU64SignedRange(input) ?: return invalid("Invalid tensor count")
            val metadataCount = readU64SignedRange(input) ?: return invalid("Invalid metadata count")
            if (metadataCount > maxMetadataEntries) return invalid("Metadata count exceeds limit")

            val values = LinkedHashMap<String, Any>()
            repeat(metadataCount.toInt()) {
                val key = readString(input) ?: return invalid("Invalid metadata key or key exceeds limit")
                val type = readU32(input) ?: return invalid("Truncated metadata type")
                val value: Any = when (type.toInt()) {
                    TYPE_UINT32 -> readU32(input) ?: return invalid("Truncated uint32 metadata value")
                    TYPE_STRING -> readString(input) ?: return invalid("Metadata string exceeds limit or is truncated")
                    else -> return invalid("Unsupported metadata type: $type")
                }
                values[key] = value
            }
            GgufMetadataResult(true, values)
        } catch (e: Exception) {
            invalid(e.message ?: e::class.java.simpleName)
        }
    }

    private fun invalid(message: String) = GgufMetadataResult(false, error = message)

    private fun readString(input: InputStream): String? {
        val length = readU64SignedRange(input) ?: return null
        if (length > maxStringBytes.toLong()) return null
        val bytes = readExactly(input, length.toInt()) ?: return null
        return bytes.toString(Charsets.UTF_8)
    }

    private fun readU32(input: InputStream): Long? {
        val bytes = readExactly(input, 4) ?: return null
        var value = 0L
        for (i in 0 until 4) value = value or ((bytes[i].toLong() and 0xffL) shl (8 * i))
        return value
    }

    private fun readU64SignedRange(input: InputStream): Long? {
        val bytes = readExactly(input, 8) ?: return null
        if ((bytes[7].toInt() and 0x80) != 0) return null
        var value = 0L
        for (i in 0 until 8) value = value or ((bytes[i].toLong() and 0xffL) shl (8 * i))
        return value
    }

    private fun readExactly(input: InputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n < 0) return null
            if (n == 0) continue
            offset += n
        }
        return out
    }

    private companion object {
        const val TYPE_UINT32 = 4
        const val TYPE_STRING = 8
    }
}
