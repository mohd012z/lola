package com.msa.lola.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CancellationException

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

data class HttpResponse(val code: Int, val body: String, val headers: Map<String, String> = emptyMap())

/**
 * P45 (thread P19E): cancellation-aware transport.
 *
 * The interface has TWO members so the SAM stays 3-arg — every existing fake
 * (`ProviderTransport { url, headers, body -> ... }`) compiles unchanged:
 *   - `post(url, headers, body)` — the SAM; a plain fake's answer.
 *   - `post4(url, headers, body, cancellation)` — the cancellation-aware
 *     entry point. The interface default just calls `post` (a fake that doesn't
 *     model cancellation); the real [UrlConnectionTransport] overrides it and
 *     aborts the live connection when the token is cancelled.
 */
interface ProviderTransport {
    fun post(url: String, headers: Map<String, String>, body: String): HttpResponse

    fun post4(
        url: String,
        headers: Map<String, String>,
        body: String,
        cancellation: Cancellation,
    ): HttpResponse = post(url, headers, body)
}

class UrlConnectionTransport : ProviderTransport {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpResponse =
        post4(url, headers, body, Cancellation.NONE)

    override fun post4(
        url: String,
        headers: Map<String, String>,
        body: String,
        cancellation: Cancellation,
    ): HttpResponse {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            headers.forEach(connection::setRequestProperty)

            // P45: a Stop reaches the socket. Android's java.net.HttpURLConnection
            // has no abort() (a desktop-JDK method absent from android.jar) — the
            // platform way to interrupt an active request is disconnect(), which
            // on Android also terminates the in-flight request.
            cancellation.onDone { runCatching { connection.disconnect() } }
            if (cancellation.cancelled) connection.disconnect()

            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (cancellation.cancelled) throw CancellationException("cancelled before response")
            val code = connection.responseCode
            if (cancellation.cancelled) throw CancellationException("cancelled while reading")
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            return HttpResponse(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty(),
                mapOf("Retry-After" to connection.getHeaderField("Retry-After").orEmpty()))
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * P43 — stateful OpenAI-compatible provider (thread P19D).
 *
 * Replaces the boolean `health()` lie (a merely-configured provider reported
 * `ready=true`) with a real [ProviderState] machine:
 *   - starts CONFIGURED (config + token present, never yet verified)
 *   - becomes READY only after a real successful round-trip
 *   - 200 → AUTHENTICATED then READY; 401/403 → AUTH_FAILED; 429 → RATE_LIMITED;
 *     bad JSON / shape → MISCONFIGURED; timeout / network / 5xx → the transient state.
 *
 * `generate()` never crashes with a raw `check()`/`error()` — it throws a typed
 * [ProviderFailure] and transitions [state] first, so the router policy can act
 * on the KIND (architecture §4).
 */
class OpenAiCompatibleProvider(
    private val config: ExternalProviderConfig,
    private val transport: ProviderTransport = UrlConnectionTransport(),
) : AIProvider {
    override val id: String = config.id
    override val isLocal: Boolean = false

    @Volatile
    var state: ProviderState = ProviderState.CONFIGURED
        private set

    override suspend fun health(): ProviderHealth =
        ProviderHealth(state.isReady, "state=${state.name}${healthDetail()}")

    private fun healthDetail(): String = when (state) {
        ProviderState.CONFIGURED -> " (configured, not yet verified)"
        ProviderState.READY -> ""
        ProviderState.AUTHENTICATED -> " (authenticated, not yet served)"
        ProviderState.AUTH_FAILED -> " — check token"
        ProviderState.MISCONFIGURED -> " — bad base URL or response format"
        ProviderState.TIMEOUT -> " — last call timed out"
        ProviderState.NETWORK_UNAVAILABLE -> " — no network"
        ProviderState.RATE_LIMITED -> " — rate limited"
        ProviderState.SERVER_ERROR -> " — upstream error"
        else -> ""
    }

    /** Transition [state] for a failure KIND (the router uses the same mapping). */
    fun transition(kind: FailureKind) {
        state = nextStateFor(id, state, kind)
    }

    override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
        require(request.prompt.isNotBlank()) { "Prompt must not be blank" }
        val messages = JSONArray()
        if (request.messages.isNotEmpty()) {
            // Agent path: the caller supplies the FULL message array verbatim
            // (assistant tool-call messages + tool result messages included), so
            // the execute-and-retry loop can replay the conversation exactly.
            request.messages.forEach { m ->
                val obj = JSONObject().put("role", m.role)
                if (m.role == "tool") {
                    // A tool result message carries the bound call id, not content.
                    obj.put("tool_call_id", m.toolCallId.orEmpty())
                    obj.put("content", m.content)
                } else {
                    obj.put("content", m.content)
                    if (m.toolCalls.isNotEmpty()) {
                        val tcs = JSONArray()
                        m.toolCalls.forEach { tc ->
                            tcs.put(
                                JSONObject()
                                    .put("id", tc.id)
                                    .put("type", "function")
                                    .put("function", JSONObject().put("name", tc.name).put("arguments", tc.arguments)),
                            )
                        }
                        obj.put("tool_calls", tcs)
                    }
                }
                messages.put(obj)
            }
        } else {
            request.system?.takeIf { it.isNotBlank() }?.let {
                messages.put(JSONObject().put("role", "system").put("content", it))
            }
            // Real multi-turn: prior turns become their own messages[] entries, in
            // order, and the current prompt is the final `user` message. When
            // `history` is empty this emits exactly [system?] + user(prompt) — the
            // pre-multi-turn shape, so every existing caller and test is unchanged.
            request.history.forEach { turn ->
                messages.put(JSONObject().put("role", turn.role).put("content", turn.content))
            }
            messages.put(JSONObject().put("role", "user").put("content", request.prompt))
        }
        val payload = JSONObject()
            .put("model", config.model)
            .put("messages", messages)
            .put("stream", false)
        // Tool/function calling: only emit `tools` when the caller provided
        // some (a bare chat request must not send an empty array — some
        // endpoints reject it). Verified live against Minda: with tools present
        // the model returns finish_reason:tool_calls and content:null.
        if (request.tools.isNotEmpty()) {
            val tools = JSONArray()
            request.tools.forEach { spec ->
                tools.put(
                    JSONObject()
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", spec.name)
                                .put("description", spec.description)
                                .put("parameters", JSONObject(spec.parameters)),
                        ),
                )
            }
            payload.put("tools", tools)
        }

        val endpoint = config.baseUrl.trimEnd('/') + "/chat/completions"
        val response = try {
            transport.post4(
                endpoint,
                mapOf(
                    "Authorization" to "Bearer " + config.apiKey,
                    "Content-Type" to "application/json",
                ),
                payload.toString(),
                cancellation,
            )
        } catch (e: Throwable) {
            val failure = when (e) {
                is ProviderFailure -> e
                is CancellationException -> Cancelled("generation cancelled")
                is SocketTimeoutException -> Timeout("provider timed out", e)
                is ConnectException -> NetworkUnavailable("provider unreachable", e)
                is UnknownHostException -> NetworkUnavailable("provider host unknown", e)
                is IOException -> ServerFailure("provider io error", e)
                else -> classifyProviderFailure(e)
            }
            // P45: a cancellation does NOT move the provider state (nextStateFor maps
            // Cancelled -> from). The socket is aborted by the token; the session is
            // the thing that becomes CANCELLED, not the provider's reachability.
            transition(failure.kind)
            throw failure
        }

        val failure: ProviderFailure? = when {
            response.code in 200..299 -> null
            response.code == 401 || response.code == 403 ->
                AuthenticationFailure("provider auth failed (HTTP ${response.code})")
            response.code == 429 -> RateLimited("provider rate limited (HTTP 429)",
                retryAfterMs = parseRetryAfterMs(response.headers))
            response.code in 400..499 ->
                AuthenticationFailure("provider rejected request (HTTP ${response.code})")
            else -> ServerFailure("provider error (HTTP ${response.code})")
        }
        if (failure != null) {
            transition(failure.kind)
            throw failure
        }

        // 200: auth succeeded. A full successful parse below advances to READY.
        state = ProviderState.AUTHENTICATED
        val root = try {
            JSONObject(response.body)
        } catch (e: Exception) {
            transition(FailureKind.InvalidResponse)
            throw InvalidResponse("provider returned invalid JSON", e)
        }
        val choices = root.optJSONArray("choices")
            ?: run { transition(FailureKind.InvalidResponse); throw InvalidResponse("response missing choices") }
        if (choices.length() == 0) {
            transition(FailureKind.InvalidResponse)
            throw InvalidResponse("response has no choices")
        }
        val message = choices.getJSONObject(0).optJSONObject("message")
            ?: run { transition(FailureKind.InvalidResponse); throw InvalidResponse("response missing message") }
        val text = message.optString("content").trim()
        // Parse tool calls (may be absent for a plain text answer).
        val toolCalls = message.optJSONArray("tool_calls")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val tc = arr.getJSONObject(i)
                    val fn = tc.optJSONObject("function") ?: continue
                    val fnName = fn.optString("name").trim()
                    if (fnName.isEmpty()) continue
                    add(
                        ToolCall(
                            id = tc.optString("id").trim(),
                            name = fnName,
                            arguments = fn.optString("arguments").trim(),
                        ),
                    )
                }
            }
        }.orEmpty()
        // A tool-call answer legitimately has content:null/empty (Minda does).
        // Only fail when there is NEITHER text NOR a tool call.
        if (text.isEmpty() && toolCalls.isEmpty()) {
            transition(FailureKind.InvalidResponse)
            throw InvalidResponse("response has empty content and no tool calls")
        }
        state = ProviderState.READY
        return GenerateResult(text, id, false, toolCalls = toolCalls)
    }
}
/**
 * RFC 9110 Retry-After: delta seconds or HTTP-date. Bounded to one day to
 * prevent malicious upstream headers from indefinitely disabling a provider.
 */
internal fun parseRetryAfterMs(headers: Map<String, String>, nowMillis: Long = System.currentTimeMillis()): Long? {
    val raw = headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
        ?.value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val seconds = raw.toLongOrNull()
    if (seconds != null) return seconds.coerceIn(0L, 86_400L) * 1_000L
    return try {
        val timestamp = java.time.ZonedDateTime.parse(raw, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli()
        (timestamp - nowMillis).coerceIn(0L, 86_400_000L)
    } catch (_: java.time.format.DateTimeParseException) {
        null
    }
}
