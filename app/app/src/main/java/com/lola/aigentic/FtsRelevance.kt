package com.lola.aigentic

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** FTS4 matchinfo('pcx') ranking. This is lexical relevance, not BM25 or embeddings. */
internal object FtsRelevance {
    data class Rank(val coverage: Int, val titleHits: Long, val totalHits: Long, val id: Long): Comparable<Rank> {
        override fun compareTo(other: Rank): Int = compareValuesBy(this, other,
            { it.coverage }, { it.titleHits }, { it.totalHits }, { it.id })
    }
    fun rank(blob: ByteArray, id: Long): Rank {
        require(blob.size >= 8 && blob.size % 4 == 0) { "Invalid FTS matchinfo" }
        val b = ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder())
        val phrases = b.int
        val columns = b.int
        require(phrases in 1..12 && columns == 2 && blob.size == 8 + phrases * columns * 12) { "Unexpected FTS matchinfo shape" }
        var coverage = 0
        var title = 0L
        var hits = 0L
        repeat(phrases) {
            var matched = false
            repeat(columns) { column ->
                val local = Integer.toUnsignedLong(b.int)
                b.int // corpus hits
                b.int // documents with hits
                if (local > 0) matched = true
                val capped = minOf(local, 3L)
                if (column == 0) title += capped
                hits += capped
            }
            if (matched) coverage++
        }
        return Rank(coverage, title, hits, id)
    }
}
