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
class ChatRunner(
    val store: ProviderStore,
    val sessions: ChatSessions,
    val client: ChatClient,
    val agentFactory: () -> ChatAgent,
    val template: () -> String,
    val workContext: () -> String,
    val statusLine: () -> String,
    val onReply: (String) -> Unit = {},
    val hybrid: HybridChatAdapter = HybridChatAdapter(client),
    val hybridSettings: HybridSettingsStore? = null
) {
    class ChatError(msg: String) : Exception(msg)

    @Volatile var activeSession: String? = null
    @Volatile var busy = false
    @Volatile var lastError: String? = null
    @Volatile var lastChat = 0L

    /** The provider this runner would use right now (session-bound or global). */
    fun resolveProvider(): Provider? = ProviderRoutingPolicy.resolve(
        store.list(),
        activeSession?.let { sid -> sessions.get(sid)?.providerId },
    )

    /** Blocking chat. Call from a worker thread (never the UI thread). */
    fun run(text: String, useAgent: Boolean) {
        if (busy) return
        val msg = text.trim()
        if (msg.isEmpty()) return
        val sid = ensureSession()
        hybridSettings?.load(sid)?.let { settings ->
            hybrid.mode = settings.mode
            hybrid.localOnly = settings.localOnly
            hybrid.cloudConsent = settings.cloudConsent
            hybrid.preferLocal = settings.preferLocal
        }
        busy = true
        lastError = null
        lastChat = System.currentTimeMillis()
        try {
            val provider = resolveProvider()
            val history = sessions.load(sid).takeLast(31)
            sessions.append(sid, ChatMessage("user", msg))
            var reply: String
            if (useAgent) {
                val agentDecision = HybridInferencePolicy.choose(
                    hybrid.mode, hybrid.localOnly, false, provider, hybrid.cloudConsent, hybrid.preferLocal
                )
                val agentProvider = if (agentDecision.route == HybridInferencePolicy.Route.CLOUD) provider else null
                sessions.append(sid, ChatMessage(
                    "agent", "agent run started (${if (agentProvider == null) "L0 local" else "L7 " + agentProvider.id})"))
                try {
                    val res = agentFactory().run(msg, workContext(), agentProvider)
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
            } else if (provider == null && hybrid.mode == HybridInferencePolicy.Mode.HYBRID && !hybrid.localOnly && hybrid.cloudConsent) {
                reply = "[L0 · no model bound — honest fallback] No provider enabled and this runtime has no " +
                    "local GGUF inference engine (deferred). Add one in the drawer → Plugins: Ollama " +
                    "(http://<host>:11434/v1), a llama.cpp server (http://<host>:8080/v1), GitHub Copilot " +
                    "API, HuggingFace Inference Providers (your hf_ token), or any OpenAI-compatible " +
                    "endpoint. Your message is stored and used as context once a provider is enabled."
            } else {
                val messages = buildList {
                    add(ChatMessage("system", template()))
                    addAll(history)
                    add(ChatMessage("user", msg))
                }
                try {
                    reply = hybrid.complete(provider, messages)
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
