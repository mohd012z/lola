package com.msa.lola.work

import java.util.Locale

/** Bounded OCR text interchange, independent of Android and the recognition SDK. */
internal object OcrImportPolicy {
    enum class Kind { IMAGE, PDF }
    const val MAX_PAGES = 8
    const val MAX_SIDE = 2048
    const val MAX_INPUT_BYTES = 20L * 1024 * 1024
    const val MAX_TEXT_BYTES = 768 * 1024
    fun kind(name: String, mime: String?): Kind? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val byName = when (ext) {
            "pdf" -> Kind.PDF
            "jpg", "jpeg", "png", "webp" -> Kind.IMAGE
            else -> null
        }
        val byMime = when (mime?.lowercase(Locale.ROOT)) {
            "application/pdf" -> Kind.PDF
            "image/jpeg", "image/png", "image/webp" -> Kind.IMAGE
            else -> null
        }
        require(byName == null || byMime == null || byName == byMime) { "Document format mismatch" }
        return byName ?: byMime
    }
    fun dimensions(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = minOf(1.0, MAX_SIDE.toDouble() / maxOf(width, height))
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }
    fun label(name: String): String = name.replace(Regex("[\\p{Cntrl}]"), " ").take(140).ifBlank { "document" } + ".ocr.txt"
    fun text(pages: List<String>, totalPages: Int): String {
        require(totalPages > 0 && pages.size == minOf(totalPages, MAX_PAGES)) { "Incomplete OCR result" }
        require(pages.any { it.isNotBlank() }) { "No recognized text" }
        val out = StringBuilder("OCR (unverified recognition); scanned ${pages.size} of $totalPages pages.\n")
        var bytes = out.toString().toByteArray(Charsets.UTF_8).size
        pages.forEachIndexed { index, page ->
            require(page.length <= MAX_TEXT_BYTES) { "OCR text exceeds limit" }
            page.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val row = "[OCR page ${index + 1}] " + line.replace('\u0000', ' ') + "\n"
                val size = row.toByteArray(Charsets.UTF_8).size
                require(size <= MAX_TEXT_BYTES - bytes) { "OCR text exceeds limit" }
                out.append(row); bytes += size
            }
        }
        return out.toString()
    }
}
