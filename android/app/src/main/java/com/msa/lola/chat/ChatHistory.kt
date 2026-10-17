package com.msa.lola.chat

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

// internal (not private) so the JVM tests can exercise the corrupt-blob
// degradation + the token-absence invariant directly on the DataStore blob.
internal val Context.chatDataStore by preferencesDataStore(name = "chat_history")

internal val CHAT_TURNS_KEY = stringPreferencesKey("chat.turns")

/**
 * One completed Q&A, flattened for persistence (no live Compose state, no
 * token). [user] is the prompt the person typed; the rest describe the answer
 * that was produced (or why it was not).
 *
 * INVARIANT: LOCAL_ONLY — the history holds only the user's own prompt + the
 * answer text + public provider/mode labels. No API token is ever written here
 * (the token lives exclusively in the Keystore-backed SecretStore, P19B/P42).
 *
 * This is the "chat history persistence with resume" half of Anam's lola
 * direction: the app survives relaunch with the conversation restored.
 */
data class StoredTurn(
    val user: String,
    val text: String = "",
    val provider: String = "",
    val local: Boolean = false,
    // Agent provenance (blank for a plain provider answer).
    val via: String = "",
    val status: String = "",
    val rounds: Int = 0,
    val tools: List<String> = emptyList(),
    // Non-blank = the turn ended in an error rather than an answer.
    val error: String = "",
    val stopped: Boolean = false,
    // The answer's evidence-state label (UNVERIFIED / VERIFIED / …).
    val evidence: String = "",
    val ts: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("user", user)
        put("text", text)
        put("provider", provider)
        put("local", local)
        put("via", via)
        put("status", status)
        put("rounds", rounds)
        put("tools", JSONArray(tools))
        put("error", error)
        put("stopped", stopped)
        put("evidence", evidence)
        put("ts", ts)
    }

    companion object {
        fun fromJson(o: JSONObject): StoredTurn = StoredTurn(
            user = o.optString("user"),
            text = o.optString("text"),
            provider = o.optString("provider"),
            local = o.optBoolean("local"),
            via = o.optString("via"),
            status = o.optString("status"),
            rounds = o.optInt("rounds"),
            tools = o.optJSONArray("tools")?.let { a -> List(a.length()) { a.optString(it) } } ?: emptyList(),
            error = o.optString("error"),
            stopped = o.optBoolean("stopped"),
            evidence = o.optString("evidence"),
            ts = o.optLong("ts"),
        )
    }
}

/**
 * DataStore-backed chat history (survives relaunch — "resume"). Backed by a
 * single JSON string pref `chat.turns` so the store is trivially atomic
 * (write the whole array) and never leaks per-turn keys.
 */
// open: the bridge-history JVM test substitutes an in-memory double.
open class ChatHistoryStore(private val context: Context) {
    open suspend fun load(): List<StoredTurn> = try {
        val text: String? = context.chatDataStore.data.first()[CHAT_TURNS_KEY]
        if (text.isNullOrBlank()) emptyList() else parse(text)
    } catch (_: Exception) {
        emptyList()
    }

    open suspend fun save(turns: List<StoredTurn>) {
        context.chatDataStore.edit { p -> p[CHAT_TURNS_KEY] = turns.toJsonArray() }
    }

    open suspend fun clear() {
        context.chatDataStore.edit { p -> p.remove(CHAT_TURNS_KEY) }
    }

    private fun List<StoredTurn>.toJsonArray(): String =
        JSONArray().apply { this@toJsonArray.forEach { put(it.toJson()) } }.toString()

    private fun parse(raw: String): List<StoredTurn> = try {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { StoredTurn.fromJson(arr.getJSONObject(it)) }
    } catch (_: Exception) {
        emptyList()
    }
}
