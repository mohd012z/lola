package com.lola.aigentic

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

/** App-private SQLite, scoped to one conversation. Model output never enters verified storage.
 * Reproduction compares the exact current deterministic result with the stored record.
 * Not a claim of full semantic retrieval or general learning.
 */
internal class KnowledgeMemory(context:Context, name:String="local-cognition-v1.db"):
    SQLiteOpenHelper(context.applicationContext,name,null,1) {
    override fun onConfigure(db:SQLiteDatabase) {
        super.onConfigure(db)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == 1) { "Cannot enable SQLite secure_delete" }
        }
    }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE memory (scope TEXT NOT NULL, question TEXT NOT NULL, answer TEXT NOT NULL, source TEXT NOT NULL, state TEXT NOT NULL CHECK(state IN ('CANDIDATE','REPRODUCIBLE')), revision INTEGER NOT NULL, updated INTEGER NOT NULL, PRIMARY KEY(scope,question,state))")
        db.execSQL("CREATE INDEX memory_scope_time ON memory(scope,updated)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int) {
        error("Explicit knowledge migration required")
    }
    data class Entry(val question:String,val answer:String,val source:String,val state:String,val revision:Int)
    companion object {
        private const val REV=1
        private const val CAP=256
        fun normalize(text:String)=text.trim().lowercase(Locale.ROOT).trimEnd('?','!','.',' ').replace(Regex("\\s+")," ")
    }
    private fun find(scope:String,key:String,state:String):Entry? =
        readableDatabase.query("memory",arrayOf("question","answer","source","state","revision"),
            "scope=? AND question=? AND state=?",arrayOf(scope,key,state),null,null,null,"1").use {
            if(it.moveToFirst())Entry(it.getString(0),it.getString(1),it.getString(2),it.getString(3),it.getInt(4))else null
        }
    private fun put(scope:String,key:String,answer:String,source:String,state:String) {
        require(scope.isNotBlank() && scope.length<=200 && key.length in 1..300 && answer.length in 1..2000 && source.length<=500)
        val db=writableDatabase
        db.beginTransaction()
        try {
            val v=ContentValues().apply {
                put("scope",scope);put("question",key);put("answer",answer);put("source",source);put("state",state)
                put("revision",REV);put("updated",System.currentTimeMillis())
            }
            check(db.insertWithOnConflict("memory",null,v,SQLiteDatabase.CONFLICT_REPLACE)!=-1L){"Knowledge write failed"}
            db.execSQL("DELETE FROM memory WHERE scope=? AND rowid NOT IN (SELECT rowid FROM memory WHERE scope=? ORDER BY updated DESC,rowid DESC LIMIT "+CAP+")",arrayOf<Any>(scope,scope))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun clear(scope:String) {
        writableDatabase.delete("memory","scope=?",arrayOf(scope))
    }
    fun answer(scope:String,text:String,history:List<ChatMessage>,status:()->String):LocalCognition.Result? {
        val q=normalize(text)
        if(q=="/knowledge clear") {
            clear(scope)
            return LocalCognition.Result("L0","Local knowledge records for this session cleared. Chat history is separate.")
        }
        if(q=="/knowledge") {
            val count=readableDatabase.rawQuery("SELECT COUNT(*) FROM memory WHERE scope=?",arrayOf(scope)).use{it.moveToFirst();it.getInt(0)}
            return LocalCognition.Result("L0","Local knowledge records: "+count+". Commands: /remember question | answer | reference; /knowledge question; /recall question; /knowledge clear.")
        }
        if(q.startsWith("/remember ")) {
            val parts=text.trim().substringAfter(' ').split('|',limit=3).map{it.trim()}
            if(parts.size!=3 || parts[0].length !in 1..300 || parts[1].length !in 1..2000 || parts[2].length !in 1..500)
                return LocalCognition.Result("L1","Use /remember question | answer | reference (reference is supplied by you, not independently checked).")
            put(scope,normalize(parts[0]),parts[1],parts[2],"CANDIDATE")
            return LocalCognition.Result("L1","Saved as USER-SUPPLIED CANDIDATE in this session only. Not verified knowledge.")
        }
        if(q.startsWith("/knowledge ")) {
            val key=normalize(text.trim().substringAfter(' '))
            val note=find(scope,key,"CANDIDATE")
            if(note!=null)return LocalCognition.Result("L1","USER-SUPPLIED CANDIDATE (not verified)\n"+note.answer+"\nReference supplied: "+note.source)
            val record=find(scope,key,"REPRODUCIBLE")
            val current=LocalCognition.reproducible(key)
            if(record!=null && record.revision==REV && current!=null && record.answer==LocalCognition.format(current))
                return LocalCognition.Result("L2","Reproduced against current rules:\n"+current.text)
            return LocalCognition.Result("L1","No matching current local knowledge record.")
        }
        if(q.startsWith("/recall ")) {
            val key=normalize(text.trim().substringAfter(' '))
            val record=find(scope,key,"REPRODUCIBLE")
            val current=LocalCognition.reproducible(key)
            if(record!=null && record.revision==REV && current!=null && record.answer==LocalCognition.format(current))
                return LocalCognition.Result("L2","Recomputed persistent result:\n"+current.text)
        }
        val direct=LocalCognition.answer(text,history,status)
        if(direct!=null && q.length<=300 && direct.level in setOf("L1","L3")) {
            val current=LocalCognition.reproducible(q)
            if(current==direct) {
                // Exact deterministic reproduction only. No promotion of model or user claims.
                val previous=find(scope,q,"REPRODUCIBLE")
                val formatted=LocalCognition.format(direct)
                if(previous!=null && previous.revision==REV && previous.answer==formatted)
                    return LocalCognition.Result("L2","Recomputed persistent result:\n"+direct.text)
                put(scope,q,formatted,"local rules v"+REV,"REPRODUCIBLE")
            }
        }
        if(direct!=null)return direct
        // Deliberately no fuzzy matching, candidate-as-fact, or unrequested external query.
        return null
    }
}
