package com.msa.lola.knowledge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.InputStream

/** Private on-device entity/fact DB. Indexed exact aliases, atomic imports, no network. */
class EntityKnowledgeDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "entity_knowledge.db", null, 1), EntityKnowledge {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE facts (query_key TEXT PRIMARY KEY NOT NULL, entity TEXT NOT NULL, question TEXT NOT NULL, answer TEXT NOT NULL, source TEXT NOT NULL, curated INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX facts_entity ON facts(entity)")
        StarterKnowledge.facts.forEach { insert(db, it) }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Unsupported knowledge DB migration: $oldVersion to $newVersion")
    }

    private fun insert(db: SQLiteDatabase, fact: EntityFact) {
        val values = ContentValues().apply {
            put("query_key", KnowledgeQuery.key(fact.question))
            put("entity", fact.entity)
            put("question", fact.question)
            put("answer", fact.answer)
            put("source", fact.source)
            put("curated", if (fact.curated) 1 else 0)
        }
        db.insertOrThrow("facts", null, values)
    }

    override fun find(question: String): EntityFact? {
        val key = KnowledgeQuery.key(question)
        if (key.isBlank() || key.length > 300) return null
        return readableDatabase.query("facts", arrayOf("entity", "question", "answer", "source", "curated"),
            "query_key = ?", arrayOf(key), null, null, null, "1").use { c ->
            if (!c.moveToFirst()) null else EntityFact(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1)
        }
    }

    fun count(): Long = android.database.DatabaseUtils.queryNumEntries(readableDatabase, "facts")

    /** TSV columns entity, question, answer, source. No overwrite, no execution, bounded input.
     * All imported facts are visibly user-supplied, not independently verified.
     */
    fun importPack(input: InputStream): Int {
        val bytes = input.use { source ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = source.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                require(out.size() + n <= 2 * 1024 * 1024) { "Knowledge pack exceeds 2 MB" }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        val text = Charsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        val facts = KnowledgePack.parse(text)
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(android.database.DatabaseUtils.queryNumEntries(db, "facts") + facts.size <= 100_000L) { "Knowledge database limit reached" }
            facts.forEach { insert(db, it) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return facts.size
    }
}
