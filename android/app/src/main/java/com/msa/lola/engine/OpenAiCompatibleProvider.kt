package com.msa.lola.engine

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ExternalProviderConfig(
    val id: String,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
) {
    init {
        require(id.isNotBlank())
        require(baseUrl.startsWith("https://")) { "External provider requires HTTPS" }
        require(model.isNotBlank())
        require(apiKey.isNotBlank())
    }
}

data class HttpResponse(val code: Int, val body: String)

fun interface ProviderTransport {
    fun post(url: String, headers: Map<String, String>, body: String): HttpResponse
}

class UrlConnectionTransport : ProviderTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            headers.forEach(connection::setRequestProperty)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return HttpResponse(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}

class OpenAiCompatibleProvider(
    private val config: ExternalProviderConfig,
    private val transport: ProviderTransport = UrlConnectionTransport(),
) : AIProvider {
    override val id: String = config.id
    override val isLocal: Boolean = false

    override suspend fun health(): ProviderHealth =
        ProviderHealth(true, "External provider configured")

    override suspend fun generate(request: GenerateRequest): GenerateResult {
        require(request.prompt.isNotBlank()) { "Prompt must not be blank" }
        val messages = JSONArray()
        request.system?.takeIf { it.isNotBlank() }?.let {
            messages.put(JSONObject().put("role", "system").put("content", it))
        }
        messages.put(JSONObject().put("role", "user").put("content", request.prompt))
        val payload = JSONObject()
            .put("model", config.model)
            .put("messages", messages)
            .put("stream", false)

        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val response = transport.post(
            endpoint,
            mapOf(
                "Authorization" to "Bearer " + config.apiKey,
                "Content-Type" to "application/json",
            ),
            payload.toString(),
        )
        check(response.code in 200..299) {
            "External provider request failed with HTTP " + response.code
        }
        val root = JSONObject(response.body)
        val choices = root.optJSONArray("choices")
            ?: error("External provider response missing choices")
        check(choices.length() > 0) { "External provider returned no choices" }
        val message = choices.getJSONObject(0).optJSONObject("message")
            ?: error("External provider response missing message")
        val text = message.optString("content").trim()
        check(text.isNotEmpty()) { "External provider returned empty content" }
        return GenerateResult(text, id, false)
    }
}
