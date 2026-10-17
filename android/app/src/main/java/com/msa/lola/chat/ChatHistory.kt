package com.msa.lola.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

// internal (not private) so the JVM tests can exercise the corrupt-blob
// degradation + the token-absence invariant directly on the DataStore blob.
internal val Context.chatDataStore by preferencesDataStore(name = "chat_history")

// One JSON-string pref PER SURFACE — the independence invariant: chat /
// work chat / AI assistant / chat bubble each own their history; nothing is
// ever shared between surfaces.
internal fun chatTurnsKey(surface: String) = stringPreferencesKey("chat.turns.$surface")

/**
 * The app's chat surfaces. Each has its OWN independent chat history
 * (Anam: "chat/work chat/ai assistant/chat bubble must have independency
 * chat history") — the store keys history per surface id, and the bridge's
 * newChat/resume act on exactly one surface at a time.
 *
 * The app currently hosts the CHAT surface in the main screen; WORK_CHAT /
 * ASSISTANT / BUBBLE are the named surfaces the shell tabs / mini-chat
 * overlay will mount — the persistence layer is surface-ready NOW so those
 * surfaces can never leak into each other's history.
 */
enum class ChatSurface(val id: String) {
    CHAT("chat"),
    WORK_CHAT("work_chat"),
    ASSISTANT("assistant"),
    BUBBLE("bubble"),
}

/**
 * One completed Q&A, flattened for persistence (no live Compose state, no
 * token). [surface] names the owning surface (independence key). [user] is
 * the prompt the person typed; the rest describe the answer that was
 * produced (or why it was not).
 *
 * INVARIANT: LOCAL_ONLY — the history holds only the user's own prompt + the
 * answer text + public provider/mode labels. No API token is ever written here
 * (the token lives exclusively in the Keystore-backed SecretStore, P19B/P42).
 *
 * This is the "chat history persistence with callback/resume" half of Anam's
 * lola direction: each surface survives relaunch with its own conversation
 * restored.
 */
data class StoredTurn(
    val surface: String = ChatSurface.CHAT.id,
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
    // Multi-agent: "Name (Capability)" of the agent that produced the answer
    // (blank = no agent / pre-multi-agent behaviour). Display label only —
    // the persona itself was prepended to the prompt, never persisted here.
    val agent: String = "",
    val ts: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("surface", surface)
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
        put("agent", agent)
        put("ts", ts)
    }

    companion object {
        fun fromJson(o: JSONObject): StoredTurn = StoredTurn(
            surface = o.optString("surface", ChatSurface.CHAT.id),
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
            agent = o.optString("agent"),
            ts = o.optLong("ts"),
        )
    }
}

/**
 * DataStore-backed chat history (survives relaunch — "resume"). ONE JSON
 * string pref per surface (`chat.turns.<surface>`) so the store is trivially
 * atomic (write the whole array) and surfaces can never share or cross-read
 * each other's history.
 *
 * open: the bridge-history JVM test substitutes an in-memory double.
 */
open class ChatHistoryStore(private val context: Context) {

    open suspend fun load(surface: String): List<StoredTurn> = try {
        val text: String? = context.chatDataStore.data.first()[chatTurnsKey(surface)]
        if (text.isNullOrBlank()) emptyList() else parse(text)
    } catch (_: Exception) {
        emptyList()
    }

    open suspend fun save(surface: String, turns: List<StoredTurn>) {
        context.chatDataStore.edit { p -> p[chatTurnsKey(surface)] = turns.toJsonArray() }
    }

    open suspend fun clear(surface: String) {
        context.chatDataStore.edit { p -> p.remove(chatTurnsKey(surface)) }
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
