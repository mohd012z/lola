package com.msa.lola.hermes

import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/** Read-only, bounded parser. Experimental v94 layout; no execution or writes. */
object HermesInspector {
    private const val MAGIC = 0x1f1903c103bc1fc6L
    private const val MAX = 32 * 1024 * 1024
    data class Report(val entry: String, val version: Long, val bytes: Int,
        val decoded: Boolean, val strings: List<String> = emptyList(),
        val functions: Long? = null, val keys: List<Literal> = emptyList(),
        val values: List<Literal> = emptyList())
    data class Literal(val tagOffset: Int, val payloadOffset: Int, val type: Int, val value: Any?)
    private fun view(a: ByteArray) = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
    private fun u(b: ByteBuffer, p: Int) = b.getInt(p).toLong() and 0xffffffffL
    private fun magic(a: ByteArray) = a.size >= 12 && view(a).getLong(0) == MAGIC
    private fun check(ok: Boolean, msg: String) { if (!ok) throw IOException(msg) }
    private fun read(inStream: InputStream, limit: Int, cancel: () -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            cancel()
            val n = inStream.read(chunk)
            if (n < 0) break
            check(n <= limit - out.size(), "Bundle exceeds analysis budget")
            out.write(chunk, 0, n)
        }
        return out.toByteArray()
    }
    fun inspect(source: InputStream, cancel: () -> Unit = {}): List<Report> {
        val input = PushbackInputStream(source, 12)
        val prefix = ByteArray(12)
        var n = 0
        while (n < prefix.size) {
            cancel()
            val r = input.read(prefix, n, prefix.size - n)
            if (r < 0) break
            n += r
        }
        input.unread(prefix, 0, n)
        if (n == 12 && magic(prefix)) return listOf(parse(read(input, MAX, cancel), "HBC", cancel))
        check(n >= 4 && view(prefix).getInt(0) == 0x04034b50, "Not a Hermes HBC or APK/ZIP")
        val results = mutableListOf<Report>()
        var entries = 0; var candidates = 0; var budget = MAX; var expanded = 0L
        val chunk = ByteArray(8192)
        // The caller owns the underlying stream.
        ZipInputStream(object : FilterInputStream(input) { override fun close() {} }).use { zip ->
            while (true) {
                cancel()
                val entry = zip.nextEntry ?: break
                check(++entries <= 10000, "Too many ZIP entries")
                val name = entry.name.lowercase(java.util.Locale.ROOT)
                val candidate = !entry.isDirectory && listOf(".hbc", ".bundle", ".jsbundle").any { name.endsWith(it) }
                if (candidate) check(++candidates <= 32, "Too many bundle candidates")
                val out = if (candidate) ByteArrayOutputStream() else null
                while (true) {
                    cancel()
                    val count = zip.read(chunk)
                    if (count < 0) break
                    expanded += count
                    check(expanded <= 256L * 1024 * 1024, "ZIP expansion budget exceeded")
                    if (out != null) {
                        check(count <= budget - out.size(), "Bundle budget exceeded")
                        out.write(chunk, 0, count)
                    }
                }
                if (out != null) {
                    val data = out.toByteArray()
                    budget -= data.size
                    if (magic(data)) results.add(parse(data, entry.name, cancel))
                }
                zip.closeEntry()
            }
        }
        check(results.isNotEmpty(), "No Hermes bytecode found in named bundle entries")
        return results
    }
    fun parse(data: ByteArray, name: String, cancel: () -> Unit = {}): Report {
        check(data.size <= MAX && magic(data), "Invalid HBC")
        val b = view(data); val ver = u(b, 8)
        if (ver != 94L) return Report(name, ver, data.size, false)
        check(data.size >= 148 && u(b, 32) == data.size.toLong(), "Invalid HBC length")
        val end = data.size - 20L
        var pos = 128L
        fun section(size: Long): Int {
            pos = (pos + 3) and -4L
            check(size >= 0 && pos <= end && size <= end - pos, "Section outside HBC")
            val start = pos.toInt(); pos += size; return start
        }
        val funcs = u(b, 40); val count = u(b, 52); val overflow = u(b, 56); val storage = u(b, 60)
        check(funcs <= 500000 && count <= 10000, "Table budget exceeded")
        section(funcs * 16); section(u(b, 44) * 4); section(u(b, 48) * 4)
        val table = section(count * 4); val over = section(overflow * 8); val store = section(storage)
        section(u(b, 80)); val ks = u(b, 84); val vs = u(b, 88)
        val k = section(ks); val v = section(vs)
        section(u(b, 64) * 8); section(u(b, 68)); section(u(b, 72) * 8); section(u(b, 76))
        section(u(b, 96) * 8); section(u(b, 100) * 8)
        val strings = mutableListOf<String>(); var chars = 0L
        for (i in 0 until count.toInt()) {
            cancel()
            val word = u(b, table + i * 4); val wide = word and 1L != 0L
            var off = (word ushr 1) and 0x7fffff; var len = word ushr 24
            if (len == 255L) {
                check(off < overflow, "Invalid overflow string")
                val p = over + off.toInt() * 8
                off = u(b, p); len = u(b, p + 4)
            }
            check(off <= storage && len * (if (wide) 2 else 1) <= storage - off, "String outside storage")
            chars += len; check(chars <= 2 * 1024 * 1024, "String budget exceeded")
            val p = store + off.toInt()
            strings.add(buildString { for (j in 0 until len.toInt()) append(if (wide) b.getChar(p + 2 * j) else (data[p+j].toInt() and 255).toChar()) })
        }
        return Report(name, ver, data.size, true, strings, funcs,
            literals(data.copyOfRange(k, k + ks.toInt()), strings, cancel),
            literals(data.copyOfRange(v, v + vs.toInt()), strings, cancel))
    }
    fun literals(data: ByteArray, strings: List<String>, cancel: () -> Unit = {}): List<Literal> {
        val b = view(data); val out = mutableListOf<Literal>(); var p = 0; var logical = 0L
        val widths = intArrayOf(0,0,0,8,4,2,1,4)
        while (p < data.size) {
            cancel()
            val tagOffset = p; val tag = data[p++].toInt() and 255
            val type = (tag ushr 4) and 7; var count = tag and 15
            if (tag and 128 != 0) { check(p < data.size, "Truncated run length"); count = count * 256 + (data[p++].toInt() and 255) }
            logical += count
            val w = widths[type]
            check(count > 0 && count * w <= data.size - p && logical <= 1000000, "Invalid literal run")
            for (j in 0 until count) {
                val off = p + j * w
                val id = when(type) { 4 -> u(b,off); 5 -> (b.getShort(off).toInt() and 65535).toLong(); 6 -> (data[off].toInt() and 255).toLong(); else -> null }
                if (id != null) check(id < strings.size, "Invalid string reference")
                val value = if (id != null) strings[id.toInt()] else when(type) { 0 -> null; 1 -> true; 2 -> false; 3 -> b.getDouble(off); else -> b.getInt(off) }
                if (out.size < 100) out.add(Literal(tagOffset, off, type, value))
            }
            p += count * w
        }
        return out
    }
}
