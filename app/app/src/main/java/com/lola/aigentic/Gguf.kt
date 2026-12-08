package com.lola.aigentic

import java.io.File
import java.io.RandomAccessFile

/**
 * GGUF header model + streaming little-endian parser (Android runtime).
 *
 * Field layout verified two ways (see lola_gguf.py): the ggml-org spec /
 * llama.cpp gguf.h, AND a real production artifact (TinyLlama-1.1B Q4_K_M:
 * magic GGUF, v3, 201 tensors, 23 KV, total_params 1,100,048,384). This is a
 * faithful port of lola_gguf.py so the Android runtime and the Python kernel
 * share one format interpretation.
 *
 * Streams with a hard parse-limit: the header (metadata + tensor descriptors)
 * is parsed WITHOUT loading the weight payload.
 */
object Gguf {
    const val MAGIC = 0x46554747.toInt() // b"GGUF" little-endian
    val KNOWN_VERSIONS = setOf(1, 2, 3)
    const val MAX_TENSOR_COUNT = 100_000L
    const val MAX_KV_COUNT = 100_000L
    const val MAX_ARRAY_COUNT = 2_000_000L
    const val MAX_STRING_LEN = 1L shl 20
    const val DEFAULT_PARSE_LIMIT = 64L * 1024 * 1024

    /** metadata value types (gguf_metadata_value_type) */
    object VT {
        const val U8 = 0; const val I8 = 1; const val U16 = 2; const val I16 = 3
        const val U32 = 4; const val I32 = 5; const val F32 = 6; const val BOOL = 7
        const val STRING = 8; const val ARRAY = 9; const val U64 = 10; const val I64 = 11; const val F64 = 12
    }

    class GgufError(msg: String) : Exception(msg)

    data class TensorInfo(
        val name: String,
        val nDimensions: Int,
        val dimensions: LongArray,
        val type: Int,
        val offset: Long
    )

    data class GgufModel(
        val version: Int,
        val tensorCount: Long,
        val metadataKvCount: Long,
        val alignment: Long,
        val metadata: Map<String, Any?>,
        val tensors: List<TensorInfo>,
        val issues: List<String>
    ) {
        val architecture: String get() = metadata["general.architecture"] as? String ?: ""
        val basename: String get() = metadata["general.basename"] as? String ?: ""
        val contextLength: Long? =
            (metadata["${architecture}.context_length"] as? Number)?.toLong()
                ?: (metadata["general.context_length"] as? Number)?.toLong()
        val fileType: Int? = (metadata["general.file_type"] as? Number)?.toInt()
        val totalParams: Long
            get() = tensors.fold(0L) { acc, t -> Math.addExact(acc, t.dimensions.fold(1L) { a, b -> Math.multiplyExact(a, b) }) }
    }

    /** Bounded little-endian reader over a RandomAccessFile (max [limit] bytes). */
    private class LEReader(f: RandomAccessFile, val limit: Long) {
        private val f = f
        var pos = 0L
            private set

        fun take(n: Int): ByteArray {
            if (n < 0) throw GgufError("negative read of $n bytes")
            if (n == 0) return ByteArray(0)
            val end = pos + n
            if (end > limit) throw GgufError("GGUF header exceeds the ${limit}-byte parse limit")
            val out = ByteArray(n)
            val cur = f.filePointer
            if (cur != pos) f.seek(pos)
            var got = 0
            while (got < n) {
                val r = f.read(out, got, n - got)
                if (r == -1) throw GgufError(
                    "truncated GGUF: need $n bytes at offset $pos, only $got remain (file ended or parse limit reached)")
                got += r
            }
            pos = end
            return out
        }

        private fun le(b: ByteArray): Long {
            var v = 0L
            for (i in b.indices.reversed()) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }

        fun u8() = take(1)[0].toInt() and 0xFF
        fun i8() = take(1)[0].toInt()
        fun u16() = le(take(2)).toInt()
        fun i16() = le(take(2)).toShort().toInt()
        fun u32() = le(take(4)).toInt()
        fun i32() = le(take(4)).toInt()
        fun u64() = le(take(8))
        fun i64() = le(take(8))
        fun f32() = java.lang.Float.intBitsToFloat(le(take(4)).toInt())
        fun f64() = java.lang.Double.longBitsToDouble(le(take(8)))

        fun string(): String {
            val len = u64()
            if (len < 0 || len > MAX_STRING_LEN) throw GgufError("implausibly long GGUF string: $len bytes")
            return take(len.toInt()).toString(Charsets.UTF_8)
        }

        fun value(vtype: Int): Any? = when (vtype) {
            VT.U8 -> u8().toLong()
            VT.I8 -> i8().toLong()
            VT.U16 -> u16().toLong()
            VT.I16 -> i16().toLong()
            VT.U32 -> u32().toLong() and 0xffffffffL
            VT.I32 -> i32().toLong()
            VT.F32 -> f32()
            VT.BOOL -> { val b = u8(); if (b > 1) throw GgufError("invalid GGUF bool value: $b"); b == 1 }
            VT.STRING -> string()
            VT.ARRAY -> {
                val etype = u32()
                val count = u64()
                if (count < 0 || count > MAX_ARRAY_COUNT || etype == VT.ARRAY) throw GgufError("implausibly large GGUF array: $count")
                (0L until count).map { value(etype) }
            }
            VT.U64 -> u64()
            VT.I64 -> i64()
            VT.F64 -> f64()
            else -> throw GgufError("unknown GGUF metadata value type: $vtype")
        }
    }

    /** Parse a GGUF header from [file]. Never reads past [limit] bytes. */
    fun parseHeader(file: File, limit: Long = DEFAULT_PARSE_LIMIT): GgufModel {
        RandomAccessFile(file, "r").use { f ->
            val r = LEReader(f, limit)

            val magic = r.u32()
            if (magic != MAGIC)
                throw GgufError("bad GGUF magic 0x${Integer.toHexString(magic)} (expected 0x46554747)")
            val version = r.u32()
            val tensorCount = r.u64()
            val kvCount = r.u64()
            if (tensorCount < 0 || kvCount < 0 || tensorCount > MAX_TENSOR_COUNT || kvCount > MAX_KV_COUNT)
                throw GgufError("implausible counts: tensor=$tensorCount kv=$kvCount")

            val issues = mutableListOf<String>()
            if (version !in KNOWN_VERSIONS)
                issues += "unsupported version $version (known: [1, 2, 3])"

            val metadata = LinkedHashMap<String, Any?>()
            val kvTotal = kvCount.toInt()
            var i = 0
            while (i < kvTotal) {
                i++
                val key = r.string()
                val vtype = r.u32()
                if (vtype < 0 || vtype > VT.F64) {
                    issues += "unknown value type $vtype in key '$key'"
                    break // cannot safely skip an unknown-typed value; stop metadata
                }
                if (metadata.containsKey(key)) throw GgufError("duplicate metadata key")
                metadata[key] = r.value(vtype)
            }

            val alignment = (metadata["general.alignment"] as? Number)?.toLong()?.takeIf { it >= 1 } ?: 32L
            val tensors = mutableListOf<TensorInfo>()
            for (i in 0 until tensorCount.toInt()) {
                val name = r.string()
                val nd = r.u32()
                if (nd !in 1..4) throw GgufError("tensor '$name' has $nd dimensions (>4)")
                val dims = LongArray(nd) { r.u64().also { if (it <= 0) throw GgufError("invalid dimension") } }
                val type = r.u32()
                val offset = r.u64().also { if (it < 0) throw GgufError("invalid offset") }
                tensors += TensorInfo(name, nd, dims, type, offset)
            }

            return GgufModel(version, tensorCount, kvCount, alignment, metadata, tensors, issues)
        }
    }
}
