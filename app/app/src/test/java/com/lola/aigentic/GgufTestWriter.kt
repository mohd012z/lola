package com.lola.aigentic

import java.io.ByteArrayOutputStream

/**
 * Test-only GGUF writer — the deterministic inverse of [Gguf.parseHeader],
 * used to build fixtures (and to prove parse(writer(x)) == x). Mirrors the
 * layout in lola_gguf.build_gguf_bytes.
 */
object GgufTestWriter {
    fun build(version: Int = 3, metadata: Map<String, Any?> = emptyMap(), tensors: List<Gguf.TensorInfo> = emptyList()): ByteArray {
        val out = ByteArrayOutputStream()
        fun le32(v: Int) { out.write(v and 0xFF); out.write((v ushr 8) and 0xFF); out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF) }
        fun le64(v: Long) { repeat(8) { out.write((v ushr (it * 8)).toInt() and 0xFF) } }
        fun str(s: String) { val b = s.toByteArray(Charsets.UTF_8); le64(b.size.toLong()); out.write(b) }
        fun scalar(vtype: Int, v: Any?) {
            when (vtype) {
                Gguf.VT.U8 -> out.write((v as Number).toInt())
                Gguf.VT.I8 -> out.write((v as Number).toInt())
                Gguf.VT.U16 -> { val x = (v as Number).toInt(); out.write(x and 0xFF); out.write((x ushr 8) and 0xFF) }
                Gguf.VT.I16 -> { val x = (v as Number).toInt(); out.write(x and 0xFF); out.write((x ushr 8) and 0xFF) }
                Gguf.VT.U32 -> le32((v as Number).toInt())
                Gguf.VT.I32 -> le32((v as Number).toInt())
                Gguf.VT.F32 -> le32(java.lang.Float.floatToRawIntBits(v as Float))
                Gguf.VT.BOOL -> out.write(if (v == true) 1 else 0)
                Gguf.VT.STRING -> str(v as String)
                Gguf.VT.U64 -> le64((v as Number).toLong())
                Gguf.VT.I64 -> le64((v as Number).toLong())
                Gguf.VT.F64 -> le64(java.lang.Double.doubleToRawLongBits(v as Double))
                else -> error("unsupported scalar $vtype")
            }
        }
        fun infer(v: Any?): Int = when (v) {
            is Boolean -> Gguf.VT.BOOL
            is String -> Gguf.VT.STRING
            is Float -> Gguf.VT.F32
            is Double -> Gguf.VT.F64
            is List<*> -> Gguf.VT.ARRAY
            is Int, is Long -> if (v is Int || (v as Long) in 0L..0xFFFFFFFFL) Gguf.VT.U32 else Gguf.VT.U64
            else -> error("unsupported value $v")
        }
        fun value(v: Any?) {
            val vt = infer(v)
            le32(vt)
            if (vt == Gguf.VT.ARRAY) {
                val list = v as List<*>
                val et = if (list.isEmpty()) Gguf.VT.U8 else infer(list[0])
                le32(et); le64(list.size.toLong())
                list.forEach { scalar(et, it) }
            } else scalar(vt, v)
        }
        out.write(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
        le32(version)
        le64(tensors.size.toLong())
        le64(metadata.size.toLong())
        metadata.forEach { (k, v) -> str(k); value(v) }
        tensors.forEach { t ->
            str(t.name); le32(t.nDimensions)
            t.dimensions.forEach { le64(it) }
            le32(t.type); le64(t.offset)
        }
        return out.toByteArray()
    }

    fun toFile(bytes: ByteArray, path: java.io.File) {
        path.outputStream().use { it.write(bytes) }
    }
}
