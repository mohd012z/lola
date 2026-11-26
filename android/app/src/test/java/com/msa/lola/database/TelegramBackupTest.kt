package com.msa.lola.database

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TelegramBackupTest {
    private val token="123456:synthetic_test_token_never_live"
    private val id=-1001234567890L
    private val bot=123456L
    private fun me()=JSONObject().put("id",bot).put("username","Loladbbot").put("is_bot",true)
    private fun chat()=JSONObject().put("id",id).put("type","supergroup").put("title","Myloladb").put("is_forum",true)
    private fun member()=JSONObject().put("user",me()).put("status","administrator").put("can_manage_topics",true)
    private fun fake(calls: MutableList<String>, override: (String,ByteArray,String)->Any? = {_,_,_->null}) =
        TelegramBackup(token) { method, body, type ->
            calls.add(method)
            override(method,body,type) ?: when(method) {
                "getMe" -> me()
                "getChat" -> chat()
                "getChatMember" -> member()
                "getWebhookInfo" -> JSONObject().put("url","")
                "getUpdates" -> JSONArray()
                "sendDocument" -> JSONObject().put("chat",chat()).put("message_id",12L).put("document",JSONObject().put("file_id","synthetic-file"))
                else -> error("Unexpected mock method")
            }
        }
    @Test fun verifyCorrectTarget(){
        val calls=mutableListOf<String>()
        assertEquals(TelegramBackup.Group(id,true,true),fake(calls).verify(id))
        assertEquals(listOf("getMe","getChat","getChatMember"),calls)
    }
    @Test fun rejectsWrongBotAndPublicDestination(){
        val calls=mutableListOf<String>()
        assertTrue(runCatching{fake(calls){m,_,_->if(m=="getMe")me().put("username","OtherBot")else null}.verify(id)}.isFailure)
        assertEquals(listOf("getMe"),calls)
        calls.clear()
        assertTrue(runCatching{fake(calls){m,_,_->if(m=="getChat")chat().put("username","public")else null}.verify(id)}.isFailure)
        assertFalse(calls.contains("sendDocument"))
    }
    @Test fun rejectsWrongMembership(){
        val calls=mutableListOf<String>()
        assertTrue(runCatching{fake(calls){m,_,_->if(m=="getChatMember")member().put("status","member")else null}.verify(id)}.isFailure)
        assertTrue(runCatching{fake(calls){m,_,_->if(m=="getChatMember")member().put("user",JSONObject().put("id",99))else null}.verify(id)}.isFailure)
    }
    @Test fun discoveryNeverAcknowledgesUpdatesOrDeletesWebhook(){
        val calls=mutableListOf<String>()
        val updates=JSONArray().put(JSONObject().put("message",JSONObject().put("chat",chat()).put("text","/lola_pair@LOLADBBOT")))
        val api=fake(calls){m,b,_ ->
            if(m=="getUpdates"){assertFalse(JSONObject(b.toString(Charsets.UTF_8)).has("offset"));updates}else null
        }
        assertEquals(listOf(id),api.discover())
        assertFalse(calls.contains("deleteWebhook"))
        assertFalse(calls.contains("sendDocument"))
    }
    @Test fun webhookBlocksPolling(){
        val calls=mutableListOf<String>()
        assertTrue(runCatching{fake(calls){m,_,_->if(m=="getWebhookInfo")JSONObject().put("url","https://example.invalid")else null}.discover()}.isFailure)
        assertEquals(listOf("getWebhookInfo"),calls)
    }
    @Test fun plaintextRejectedBeforeNetwork(){
        val calls=mutableListOf<String>()
        assertTrue(runCatching{fake(calls).upload(id,"plain text".toByteArray())}.isFailure)
        assertTrue(calls.isEmpty())
    }
    @Test fun uploadIsOneEncryptedMultipartCall(){
        val calls=mutableListOf<String>()
        val secret="never-send-plaintext-12345"
        val envelope=BackupCipher.seal(secret.toByteArray(),"test only recovery password".toCharArray())
        val api=fake(calls){m,b,t ->
            if(m=="sendDocument"){
                assertTrue(t.startsWith("multipart/form-data; boundary="))
                assertTrue(b.toString(Charsets.ISO_8859_1).contains("name=\"chat_id\"\r\n\r\n"+id))
                assertFalse(b.toString(Charsets.ISO_8859_1).contains(secret))
                assertFalse(b.toString(Charsets.ISO_8859_1).contains(token))
            }
            null
        }
        assertEquals(TelegramBackup.Receipt(12L,"synthetic-file"),api.upload(id,envelope))
        assertEquals(listOf("getMe","getChat","getChatMember","sendDocument"),calls)
    }
    @Test fun invalidReceiptIsNotRetried(){
        val calls=mutableListOf<String>()
        val envelope=BackupCipher.seal(byteArrayOf(1),"test only recovery password".toCharArray())
        val api=fake(calls){m,_,_->if(m=="sendDocument")JSONObject().put("chat",chat().put("id",-8)).put("message_id",1).put("document",JSONObject().put("file_id","x"))else null}
        assertTrue(runCatching{api.upload(id,envelope)}.isFailure)
        assertEquals(1,calls.count{it=="sendDocument"})
    }
}
