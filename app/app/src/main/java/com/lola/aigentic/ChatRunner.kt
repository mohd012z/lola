package com.lola.aigentic

/**
 * Chat runner — the ONE chat pipeline shared by the main WebView UI and the
 * system-overlay mini chat (v0.2.5). Pure JVM: no Android imports, fully
 * unit-testable with a fake [ChatClient].
 *
 *   - session-bound provider wins over the globally active provider
 *   - agent mode: provider plans from the fixed tool vocabulary, local
 *     deterministic executor runs it (LLM never executes)
 *   - no provider: honest labeled L0 fallback (no fake model output)
 *   - one request at a time ([busy]); state surfaced through @Volatile fields
 *     that the UIs poll.
 */
internal class ChatRunner(
    val store: ProviderStore,
    val sessions: ChatSessions,
    val client: ChatClient,
    val agentFactory: () -> ChatAgent,
    val template: () -> String,
    val workContext: () -> String,
    val statusLine: () -> String,
    val onReply: (String) -> Unit = {},
    val localOnly: () -> Boolean = { false },
    val localSelected: () -> Boolean = { false },
    val localAnswer: ((String, List<ChatMessage>, String) -> String)? = null,
    val directAnswer: ((String, List<ChatMessage>, String) -> String)? = null,
    internal val cognition: ((String, String, List<ChatMessage>, () -> String) -> LocalCognition.Result?)? = null
) {
    class ChatError(msg: String) : Exception(msg)

    @Volatile var activeSession: String? = null
    @Volatile var busy = false
    @Volatile var lastError: String? = null
    @Volatile var lastChat = 0L

    /** The provider this runner would use right now (session-bound or global). */
    fun resolveProvider(): Provider? {
        activeSession?.let { sid ->
            sessions.get(sid)?.providerId
                ?.takeIf { it.isNotBlank() }
                ?.takeIf { pid -> store.get(pid) != null }
                ?.let { pid -> return store.get(pid)?.takeIf { it.enabled } }
        }
        return store.active
    }

    /** Blocking chat. Call from a worker thread (never the UI thread). */
    fun run(text: String, useAgent: Boolean) {
        if (busy) return
        val msg = text.trim()
        if (msg.isEmpty()) return
        val sid = ensureSession()
        busy = true
        lastError = null
        lastChat = System.currentTimeMillis()
        try {
            val offline = localOnly()
            val provider = if (offline || sessions.get(sid)?.workId != null || useAgent) null else resolveProvider()
            val history = sessions.load(sid).filter { it.role == "user" || it.role == "assistant" }.takeLast(31)
            sessions.append(sid, ChatMessage("user", msg))
            var reply: String
            val localRoute = offline || (provider == null && localSelected())
            val status = { statusLine().ifBlank { "[L0] Local runtime available; model readiness not tested." } }
            val fast = if(cognition!=null) cognition.invoke(sid,msg,history,status) else LocalCognition.answer(msg,history,status)
            if (PublicWebSearch.query(msg) != null) {
                reply = "[L7] Use public Chat for explicit web search."
            } else if (fast != null) {
                reply = LocalCognition.format(fast)
            } else if ((!useAgent || !FastContext.wantsEvidence(msg)) && localRoute) {
                reply = try {
                    (directAnswer ?: localAnswer)?.invoke(msg, history, template()) ?: error("Local GGUF engine unavailable")
                } catch (e: Exception) {
                    lastError = "local GGUF: " + e.message
                    "[LOCAL error] " + e.message
                }
            } else if (useAgent) {
                sessions.append(sid, ChatMessage(
                    "agent", "agent run started (${if (localRoute) "GGUF local" else if (provider == null) "L0 local" else "L7 " + provider.id})"))
                try {
                    val localModel: ((String) -> String)? = if (localRoute) { prompt ->
                        localAnswer?.invoke(prompt, emptyList(), template()) ?: error("Local GGUF engine unavailable")
                    } else null
                    val res = agentFactory().run(msg, workContext(), provider, localModel)
                    res.plan.forEach { s ->
                        sessions.append(sid, ChatMessage("tool", "plan: ${s.tool} ${s.args} — ${s.rationale}"))
                    }
                    res.rejected.forEach { sessions.append(sid, ChatMessage("tool", "rejected: $it")) }
                    res.observations.forEach { sessions.append(sid, ChatMessage("tool", it)) }
                    reply = "(${res.source}) " + res.answer
                    if (res.rejected.isNotEmpty())
                        reply += "\n\n[agent: " + res.rejected.size + " step(s) rejected: " +
                            res.rejected.joinToString("; ") + "]"
                } catch (e: Exception) {
                    lastError = "agent error: " + e.message
                    reply = "[agent failed] " + e.message
                }
            } else if (provider == null) {
                reply = "[L0 · no model bound — honest fallback] No provider enabled and this runtime has no " +
                    "active GGUF model. Select a model or add a provider in the drawer → Plugins: Ollama " +
                    "(http://<host>:11434/v1), a llama.cpp server (http://<host>:8080/v1), GitHub Copilot " +
                    "API, HuggingFace Inference Providers (your hf_ token), or any OpenAI-compatible " +
                    "endpoint. Your message is stored and used as context once a provider is enabled."
            } else {
                val messages = buildList {
                    add(ChatMessage("system", template()))
                    // Legacy history is not implicitly exported.
                    add(ChatMessage("user", msg))
                }
                try {
                    reply = client.complete(provider, messages)
                } catch (e: Exception) {
                    lastError = "provider error: " + e.message
                    reply = "[L7 attempt failed] " + e.message + " — check the provider base URL / key / " +
                        "model in the drawer → Plugins. The message was stored; retry when fixed."
                }
            }
            sessions.append(sid, ChatMessage("assistant", reply))
            onReply(reply)
        } finally {
            busy = false
        }
    }

    fun ensureSession(): String {
        activeSession?.let { sid -> if (sessions.get(sid) != null) return sid }
        val sid = sessions.create("Chat", null)
        activeSession = sid
        return sid
    }
}
