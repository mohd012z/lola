package com.msa.lola.telegram

import org.json.JSONObject
import java.net.URI

internal data class RemoteJob(val id: String, val prompt: String)

internal object BridgeProtocol {
    private val idPattern = Regex("[A-Za-z0-9_-]{1,80}")
    fun validateEndpoint(value: String): String {
        val uri = URI(value.trim())
        require(uri.scheme == "wss" && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.query == null && uri.fragment == null) {
            "Use a secure wss:// gateway URL without credentials or query parameters"
        }
        return uri.toASCIIString()
    }

    fun parse(text: String): RemoteJob {
        require(text.length <= 100000)
        val json = JSONObject(text)
        require(json.getInt("v") == 1 && json.getString("type") == "inference.request")
        val id = json.getString("job_id")
        val prompt = json.getString("prompt").trim()
        require(idPattern.matches(id) && prompt.isNotEmpty() && prompt.length <= 8000)
        return RemoteJob(id, prompt)
    }

    fun result(id: String, status: String, text: String): String =
        JSONObject().put("v", 1).put("type", "inference.result").put("job_id", id)
            .put("status", status).put("provider", "local-gguf")
            .put("text", text.take(16000)).toString()
}
