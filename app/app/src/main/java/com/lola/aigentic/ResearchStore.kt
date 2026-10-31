package com.lola.aigentic

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** App-private, bounded independent metadata index. Uses Android's SQLite runtime. */
internal class ResearchStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "lola_public_research.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE research_items (
            id TEXT PRIMARY KEY NOT NULL,
            source TEXT NOT NULL,
            category TEXT NOT NULL,
            title TEXT NOT NULL,
            url TEXT NOT NULL,
            summary TEXT NOT NULL,
            published_ms INTEGER NOT NULL,
            retrieved_ms INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("CREATE INDEX research_retrieved ON research_items(retrieved_ms DESC)")
        db.execSQL("CREATE INDEX research_source ON research_items(source)")
    }

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        // Schema v1 only. A future migration must preserve collected sources.
        if (previous != current) throw IllegalStateException("research database migration required")
    }

    @Synchronized fun upsert(items: List<ResearchItem>): Int {
        if (items.isEmpty()) return 0
        val db = writableDatabase
        var saved = 0
        db.beginTransaction()
        try {
            for (r in items.take(100)) {
                val values = ContentValues().apply {
                    put("id", r.id)
                    put("source", r.source)
                    put("category", r.category)
                    put("title", r.title)
                    put("url", r.url)
                    put("summary", r.summary)
                    put("published_ms", r.publishedAtMs)
                    put("retrieved_ms", r.retrievedAtMs)
                }
                if (db.insertWithOnConflict("research_items", null, values,
                        SQLiteDatabase.CONFLICT_REPLACE) != -1L) saved++
            }
            // Storage budget: preserve freshest 3,000 cited references.
            db.execSQL("""DELETE FROM research_items WHERE id NOT IN
                (SELECT id FROM research_items ORDER BY retrieved_ms DESC, id LIMIT ?)
                """.trimIndent(), arrayOf<Any>(ResearchPolicy.MAX_STORED_ITEMS))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return saved
    }

    private fun rows(cursor: Cursor): List<ResearchItem> {
        val result = ArrayList<ResearchItem>()
        cursor.use { c ->
            while (c.moveToNext()) {
                result.add(ResearchItem(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(4), c.getString(5), c.getLong(6), c.getLong(7)
                ))
            }
        }
        return result
    }

    @Synchronized fun search(query: String, max: Int = 60): List<ResearchItem> {
        val q = query.trim()
        val cap = max.coerceIn(1, 100)
        val cols = "id, source, category, title, url, summary, published_ms, retrieved_ms"
        if (q.isBlank()) {
            return rows(readableDatabase.rawQuery(
                "SELECT $cols FROM research_items ORDER BY retrieved_ms DESC LIMIT ?",
                arrayOf(cap.toString())))
        }
        // SQL parameters protect from injection; escape LIKE's wildcards so
        // user text is interpreted literally rather than a wildcard pattern.
        val terms = q.split(Regex("\\s+")).take(6).map { term ->
            term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        }
        val predicates = terms.joinToString(" OR ") {
            "(title LIKE ? ESCAPE '\\' OR summary LIKE ? ESCAPE '\\')"
        }
        val bindings = terms.flatMap { listOf("%$it%", "%$it%") } + cap.toString()
        return rows(readableDatabase.rawQuery(
            "SELECT $cols FROM research_items WHERE $predicates " +
                "ORDER BY retrieved_ms DESC LIMIT ?", bindings.toTypedArray()))
    }

    @Synchronized fun size(): Int = readableDatabase.rawQuery(
        "SELECT count(1) FROM research_items", null).use {
        if (it.moveToFirst()) it.getInt(0) else 0
    }
}
