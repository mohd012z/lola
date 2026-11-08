package com.lola.aigentic

import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

/** Offline, per-Work OCR index. Never opens a network connection. */
class WorkIndexBridge(private val cacheRoot: File) : AutoCloseable {
    data class State(val phase: String, val files: Int, val pages: Int)
    private data class Entry(val source: String, val page: Int, val text: String)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private var closed = false
    private val entries = mutableMapOf<String, List<Entry>>()
    private val states = mutableMapOf<String, State>()
    private val idRule = Regex("[A-Za-z0-9_-]{1,100}")
    private val fileRule = Regex("[0-9a-f]{64}\\.txt")
    private fun valid(id: String) { require(idRule.matches(id)) { "Invalid Work identifier" } }

    @Synchronized fun state(id: String): State {
        valid(id)
        return states[id] ?: State("NOT_INDEXED", 0, 0)
    }

    @Synchronized fun rebuild(id: String): Boolean {
        valid(id)
        if (closed || states[id]?.phase == "INDEXING") return false
        entries.remove(id)
        states[id] = State("INDEXING", 0, 0)
        try { worker.execute {
            try {
                val next = ArrayList<Entry>()
                var count = 0
                val folder = File(cacheRoot, id)
                require(!java.nio.file.Files.isSymbolicLink(folder.toPath()))
                for (file in (folder.listFiles() ?: emptyArray()).filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) && fileRule.matches(it.name) }.sortedBy { it.name }.take(100)) {
                    if (file.length() > 20L * 1024 * 1024) continue
                    val checkpoint = next.size
                    try {
                        file.bufferedReader().use { reader ->
                            val sourceLine = reader.readLine() ?: error("missing header")
                            require(sourceLine.startsWith("SOURCE: "))
                            val source = sourceLine.removePrefix("SOURCE: ").take(2048)
                            var page = 0
                            var lines = 0
                            while (lines++ < 250000) {
                                val line = reader.readLine() ?: break
                                if (line.startsWith("PAGE ")) page = line.substring(5).toIntOrNull() ?: 0
                                else if (page > 0 && line.isNotBlank()) {
                                    require(next.size < 50000)
                                    next.add(Entry(source, page, line.take(1000)))
                                }
                            }
                            require(lines <= 250000)
                        }
                        count++
                    } catch (_: Exception) { next.subList(checkpoint, next.size).clear() }
                }
                synchronized(this) {
                    if (closed) return@execute
                    entries[id] = next.toList()
                    states[id] = State("READY", count, next.map { it.source to it.page }.distinct().size)
                }
            } catch (_: Exception) {
                synchronized(this) { states[id] = State(if (closed) "CLOSED" else "FAILED", 0, 0) }
            }
        } } catch (_: RejectedExecutionException) {
            states[id] = State("FAILED", 0, 0)
            return false
        }
        return true
    }

    @Synchronized fun search(id: String, query: String): String {
        valid(id)
        if (closed) return "[LOCAL DOCUMENT SEARCH] Index closed."
        val data = entries[id] ?: return "[LOCAL DOCUMENT SEARCH] Index not ready. Open Work and rebuild the index."
        val terms = Regex("[\\p{L}\\p{N}]{2,}").findAll(query.lowercase(Locale.ROOT)).map { it.value }.distinct().take(8).toList()
        if (terms.isEmpty()) return "[LOCAL DOCUMENT SEARCH] Enter a search term."
        val hits = data.asSequence().filter { item ->
            val text = item.text.lowercase(Locale.ROOT)
            terms.all { text.contains(it) }
        }.take(5).mapIndexed { n, item ->
            "${n + 1}. Source: ${item.source.replace('\n', ' ').take(200)} | page ${item.page}\n${item.text.take(280)}"
        }.toList()
        return if (hits.isEmpty()) "[LOCAL DOCUMENT SEARCH] No matches in this Work." else
            "[LOCAL DOCUMENT SEARCH — not an AI-generated answer]\n" + hits.joinToString("\n\n")
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        worker.shutdownNow()
        entries.clear()
        states.keys.toList().forEach { id ->
            if (states[id]?.phase == "INDEXING") states[id] = State("CLOSED", 0, 0)
        }
    }
}
