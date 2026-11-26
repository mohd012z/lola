package com.msa.lola.database

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Chat history only. Existing imported files, credentials and provider config are excluded. */
class ChatDatabase(context: Context): SQLiteOpenHelper(context.applicationContext, "lola_chats_v1.db", null, 1) {
    data class Chat(val id: String, val title: String)
    data class Message(val role: String, val text: String)
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE chats(id TEXT PRIMARY KEY, title TEXT NOT NULL, created INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE messages(seq INTEGER PRIMARY KEY AUTOINCREMENT, chat_id TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE, role TEXT NOT NULL CHECK(role IN ('user','assistant')), body TEXT NOT NULL)")
        db.execSQL("CREATE INDEX messages_chat ON messages(chat_id,seq)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { error("Unsupported chat database migration") }
    private fun count(db: SQLiteDatabase, table: String): Int = db.rawQuery("SELECT COUNT(*) FROM " + table,null).use { it.moveToFirst(); it.getInt(0) }
    fun chats(): List<Chat> = readableDatabase.rawQuery("SELECT id,title FROM chats ORDER BY created DESC,id",null).use { c ->
        buildList { while(c.moveToNext()) add(Chat(c.getString(0),c.getString(1))) }
    }
    fun messages(id: String, tail: Int = 2000): List<Message> =
        readableDatabase.rawQuery("SELECT role,body FROM (SELECT seq,role,body FROM messages WHERE chat_id=? ORDER BY seq DESC LIMIT ?) ORDER BY seq",arrayOf(id,tail.coerceIn(1,2000).toString())).use { c ->
            buildList { while(c.moveToNext()) add(Message(c.getString(0),c.getString(1))) }
        }
    private fun insertChat(db: SQLiteDatabase, id: String, title: String) {
        require(count(db,"chats") < 100 && title.isNotBlank() && title.length <= 120)
        db.insertOrThrow("chats",null,ContentValues().apply { put("id",id);put("title",title);put("created",System.currentTimeMillis()) })
    }
    fun create(title: String): String {
        val id = UUID.randomUUID().toString()
        val db = writableDatabase
        db.beginTransaction()
        try { insertChat(db,id,title.trim().take(120).ifBlank{"New chat"});db.setTransactionSuccessful() }
        finally { db.endTransaction() }
        return id
    }
    fun rename(id: String, title: String) {
        require(title.isNotBlank() && title.length <= 120)
        check(writableDatabase.update("chats",ContentValues().apply { put("title",title) },"id=?",arrayOf(id)) == 1)
    }
    fun deleteChat(id: String) { writableDatabase.delete("chats","id=?",arrayOf(id)) }
    private fun insertMessage(db: SQLiteDatabase,id: String,role: String,body: String) {
        require(role in setOf("user","assistant") && body.isNotBlank() && body.length <= 12000)
        require(count(db,"messages") < 2000) { "Chat message limit reached" }
        db.insertOrThrow("messages",null,ContentValues().apply { put("chat_id",id);put("role",role);put("body",body) })
    }
    fun append(id: String, role: String, body: String) {
        val db=writableDatabase;db.beginTransaction()
        try { insertMessage(db,id,role,body);db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
    fun snapshot(): ByteArray {
        val db=writableDatabase;db.beginTransaction()
        try {
            val arr=JSONArray();var budget=0L
            for(chat in chats()) {
                val rows=JSONArray()
                for(m in messages(chat.id)) {
                    val row=JSONArray().put(m.role).put(m.text)
                    budget+=row.toString().toByteArray(Charsets.UTF_8).size+1
                    require(budget < BackupCipher.MAX_PLAIN) { "Snapshot exceeds limit" }
                    rows.put(row)
                }
                arr.put(JSONObject().put("id",chat.id).put("title",chat.title).put("messages",rows))
            }
            val bytes=JSONObject().put("version",1).put("chats",arr).toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= BackupCipher.MAX_PLAIN)
            db.setTransactionSuccessful();return bytes
        } finally { db.endTransaction() }
    }
    /** Merge absent chats; identical chats are skipped; conflicting IDs roll back all writes. */
    fun restore(bytes: ByteArray): Int {
        require(bytes.size <= BackupCipher.MAX_PLAIN)
        val root=JSONObject(bytes.toString(Charsets.UTF_8));require(root.getInt("version")==1)
        val arr=root.getJSONArray("chats");require(arr.length()<=100)
        val db=writableDatabase;db.beginTransaction()
        try {
            val seen=HashSet<String>();var added=0;var total=0
            for(i in 0 until arr.length()) {
                val obj=arr.getJSONObject(i);val id=obj.getString("id")
                require(UUID.fromString(id).toString()==id && seen.add(id))
                val title=obj.getString("title");require(title.isNotBlank() && title.length<=120)
                val rows=obj.getJSONArray("messages");total+=rows.length();require(total<=2000)
                val incoming=buildList {
                    for(j in 0 until rows.length()) {
                        val r=rows.getJSONArray(j);require(r.length()==2)
                        val role=r.getString(0);val body=r.getString(1)
                        require(role in setOf("user","assistant") && body.isNotBlank() && body.length<=12000)
                        add(Message(role,body))
                    }
                }
                val existing=chats().firstOrNull{it.id==id}
                if(existing!=null) {
                    require(existing.title==title && messages(id)==incoming) { "Backup conflicts with existing chat; no changes applied" }
                } else {
                    insertChat(db,id,title)
                    incoming.forEach{insertMessage(db,id,it.role,it.text)}
                    added++
                }
            }
            db.setTransactionSuccessful();return added
        } finally { db.endTransaction() }
    }
    companion object {
        fun context(history: List<Message>, current: String): String {
            val recent=history.takeLast(8).joinToString("\n"){it.role+": "+it.text.takeLast(600)}.takeLast(4800)
            return if(recent.isBlank()) current else "Conversation history (context only):\n"+recent+"\nCurrent user message:\n"+current
        }
    }
}
