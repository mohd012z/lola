package com.msa.lola.database

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Fixed Telegram origin, no credentials in logs or exception messages; no automatic retries. */
class TelegramBackup internal constructor(private val token: String, private val mockRequest: ((String, ByteArray, String) -> Any)? ) {
    constructor(token: String) : this(token, null)
    init { require(Regex("[0-9]{5,20}:[A-Za-z0-9_-]{20,100}").matches(token)) { "Invalid bot token format" } }
    data class Group(val id: Long, val forum: Boolean, val manageTopics: Boolean)
    data class Receipt(val messageId: Long, val fileId: String)
    private fun call(method: String, body: ByteArray, type: String): Any {
        mockRequest?.let { return it(method, body, type) }
        var c: HttpURLConnection?=null
        try {
            val connection=URL("https://api.telegram.org/bot"+token+"/"+method).openConnection() as HttpURLConnection
            c=connection;connection.instanceFollowRedirects=false;connection.requestMethod="POST"
            connection.connectTimeout=15000;connection.readTimeout=30000;connection.doOutput=true
            connection.setRequestProperty("Content-Type",type);connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use{it.write(body)}
            val status=connection.responseCode
            if(status !in 200..299) throw IOException("Telegram rejected request (HTTP "+status+")")
            val obj=JSONObject(connection.inputStream.use { bounded(it,1024*1024) }.toString(Charsets.UTF_8))
            if(!obj.optBoolean("ok")) throw IOException("Telegram rejected request")
            return obj.get("result")
        } catch(e: Exception) {
            // Do not propagate exception causes or response bodies: URL may include the token.
            throw IOException(if(e is IOException && e.message?.startsWith("Telegram rejected request")==true) e.message else "Telegram request failed; upload outcome may be unknown")
        } finally { c?.disconnect() }
    }
    private fun json(method: String, data: JSONObject=JSONObject()): Any = call(method,data.toString().toByteArray(Charsets.UTF_8),"application/json")
    fun verify(id: Long): Group {
        TelegramBackupRules.requireGroupId(id)
        val me=json("getMe") as JSONObject
        TelegramBackupRules.requireBot(me.optString("username"),me.optBoolean("is_bot"))
        val chat=json("getChat",JSONObject().put("chat_id",id)) as JSONObject
        TelegramBackupRules.requireDestination(id,chat.getLong("id"),chat.optString("type"),chat.optString("title"),chat.optString("username"),chat.optJSONArray("active_usernames")?.length() ?: 0)
        val member=json("getChatMember",JSONObject().put("chat_id",id).put("user_id",me.getLong("id"))) as JSONObject
        TelegramBackupRules.requireAdmin(member.optString("status"),member.getJSONObject("user").getLong("id"),me.getLong("id"))
        return Group(id,chat.optBoolean("is_forum"),member.optBoolean("can_manage_topics"))
    }
    /** Inspect unconfirmed updates only, never advance offset or change webhooks. */
    fun discover(): List<Long> {
        val hook=json("getWebhookInfo") as JSONObject
        require(hook.optString("url").isBlank()) { "Bot has a webhook; use manual group ID instead" }
        val updates=json("getUpdates",JSONObject().put("limit",100).put("timeout",0)) as org.json.JSONArray
        val ids=linkedSetOf<Long>()
        for(i in 0 until updates.length()) {
            val msg=updates.optJSONObject(i)?.optJSONObject("message") ?: continue
            val chat=msg.optJSONObject("chat") ?: continue
            val command=msg.optString("text").trim()
            if(TelegramBackupRules.pairingCommand(command) && chat.optString("title")=="Myloladb" && chat.optLong("id")<0)
                ids.add(chat.getLong("id"))
        }
        return ids.filter { runCatching { verify(it) }.isSuccess }
    }
    /** Caller must obtain explicit consent for each upload. Re-check destination every time. */
    fun upload(id: Long, encrypted: ByteArray): Receipt {
        TelegramBackupRules.requireEnvelope(encrypted)
        verify(id)
        val boundary="lola-"+UUID.randomUUID()
        val out=ByteArrayOutputStream()
        fun write(s: String){out.write(s.toByteArray(Charsets.UTF_8))}
        write("--"+boundary+"\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n"+id+"\r\n")
        write("--"+boundary+"\r\nContent-Disposition: form-data; name=\"disable_notification\"\r\n\r\ntrue\r\n")
        write("--"+boundary+"\r\nContent-Disposition: form-data; name=\"document\"; filename=\"lola-"+System.currentTimeMillis()+".lolabk\"\r\nContent-Type: application/octet-stream\r\n\r\n")
        out.write(encrypted);write("\r\n--"+boundary+"--\r\n")
        val result=call("sendDocument",out.toByteArray(),"multipart/form-data; boundary="+boundary) as JSONObject
        val actual=result.getJSONObject("chat").getLong("id")
        val messageId=result.getLong("message_id")
        val fileId=result.getJSONObject("document").getString("file_id")
        TelegramBackupRules.requireReceipt(id,actual,messageId,fileId)
        return Receipt(messageId,fileId)
    }
    companion object {
        fun bounded(input: InputStream, limit: Int): ByteArray {
            val out=ByteArrayOutputStream();val b=ByteArray(8192)
            while(true){val n=input.read(b);if(n<0)break;require(n>0 && n<=limit-out.size()){"Input exceeds size limit"};out.write(b,0,n)}
            return out.toByteArray()
        }
    }
}
