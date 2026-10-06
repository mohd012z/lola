package com.msa.lola.gguf

import java.io.InputStream

data class GgufInspection(
    val valid: Boolean,
    val magic: String? = null,
    val version: Int? = null,
    val tensorCount: Long? = null,
    val metadataCount: Long? = null,
    val error: String? = null
)

/**
 * Read-only GGUF structural inspector. This first stage intentionally reads
 * only the fixed header and never writes to or seeks within the model file.
 */
class GgufInspector {
    fun inspect(input: InputStream): GgufInspection {
        return try {
            val magicBytes = readExactly(input, 4) ?: return GgufInspection(false, error = "Truncated GGUF magic")
            val magic = magicBytes.toString(Charsets.US_ASCII)
            if (magic != "GGUF") return GgufInspection(false, magic = magic, error = "Invalid GGUF magic")

            val versionBytes = readExactly(input, 4) ?: return GgufInspection(false, magic = magic, error = "Truncated GGUF version")
            val version = leUInt32(versionBytes)
            if (version !in 1L..3L) {
                return GgufInspection(false, magic = magic, version = version.toInt(), error = "Unsupported GGUF version")
            }

            val tensorBytes = readExactly(input, 8) ?: return GgufInspection(false, magic, version.toInt(), error = "Truncated tensor count")
            val metadataBytes = readExactly(input, 8) ?: return GgufInspection(false, magic, version.toInt(), error = "Truncated metadata count")
            val tensors = leUInt64Checked(tensorBytes) ?: return GgufInspection(false, magic, version.toInt(), error = "Tensor count exceeds signed range")
            val metadata = leUInt64Checked(metadataBytes) ?: return GgufInspection(false, magic, version.toInt(), error = "Metadata count exceeds signed range")

            GgufInspection(true, magic, version.toInt(), tensors, metadata)
        } catch (e: Exception) {
            GgufInspection(false, error = e.message ?: e::class.java.simpleName)
        }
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

    private fun leUInt32(bytes: ByteArray): Long {
        var value = 0L
        for (i in 0 until 4) value = value or ((bytes[i].toLong() and 0xffL) shl (8 * i))
        return value
    }

    private fun leUInt64Checked(bytes: ByteArray): Long? {
        // GGUF uses uint64. Kotlin Long is signed, so reject values that would
        // overflow rather than silently turning them negative.
        if ((bytes[7].toInt() and 0x80) != 0) return null
        var value = 0L
        for (i in 0 until 8) value = value or ((bytes[i].toLong() and 0xffL) shl (8 * i))
        return value
    }
}
