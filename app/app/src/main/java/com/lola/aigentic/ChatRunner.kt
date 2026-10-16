package com.lola.aigentic

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * One process-wide gate for the main WebView and system overlay. Both write
 * into the same chat store and must never interleave user/assistant turns.
 * The independently stored AI Assistant is intentionally outside this gate.
 */
internal object ChatSurfaceGate {
    private val active = AtomicBoolean(false)
    fun tryAcquire(): Boolean = active.compareAndSet(false, true)
    fun release() { active.set(false) }
}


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
    val onReply: (String) -> Unit = {}
) {
    class ChatError(msg: String) : Exception(msg)

    @Volatile var activeSession: String? = null
    private val running = AtomicBoolean(false)
    val busy: Boolean get() = running.get()
    @Volatile var lastError: String? = null
    @Volatile var lastChat = 0L

    /** The provider this runner would use right now (session-bound or global). */
    fun resolveProvider(sessionId: String? = activeSession): Provider? {
        sessionId?.let { sid ->
            sessions.get(sid)?.providerId
                ?.takeIf { it.isNotBlank() }
                ?.takeIf { pid -> store.get(pid) != null }
                ?.let { pid -> return store.get(pid) }
        }
        return store.active
    }

    /**
     * Reserve a single request before launching work. Explicitly pinned session
     * IDs never fall back to another conversation when deleted or malformed.
     */
    private fun acquireSession(message: String, sessionId: String?): String? {
        if (message.isBlank() || !running.compareAndSet(false, true)) return null
        if (!ChatSurfaceGate.tryAcquire()) {
            running.set(false)
            return null
        }
        return try {
            val resolved = if (sessionId == null) ensureSession()
                else runCatching { sessions.get(sessionId)?.id }.getOrNull()
            if (resolved == null) {
                running.set(false)
                ChatSurfaceGate.release()
            }
            resolved
        } catch (e: Exception) {
            running.set(false)
            ChatSurfaceGate.release()
            lastError = "session error: " + e.message
            null
        }
    }

    /** Blocking chat. Returns false when input is empty, busy or session missing. */
    fun run(text: String, useAgent: Boolean, sessionId: String? = null): Boolean {
        val msg = text.trim()
        val sid = acquireSession(msg, sessionId) ?: return false
        try {
            execute(msg, useAgent, sid)
        } finally {
            running.set(false)
            ChatSurfaceGate.release()
        }
        return true
    }

    /**
     * Nonblocking send for UI callers. The reservation happens BEFORE returning
     * so the composer may only be cleared for an accepted request.
     */
    fun runAsync(text: String, useAgent: Boolean, sessionId: String? = null): Boolean {
        val msg = text.trim()
        val sid = acquireSession(msg, sessionId) ?: return false
        return try {
            thread(name = "lola-chat-request") {
                try {
                    execute(msg, useAgent, sid)
                } catch (e: Exception) {
                    lastError = "runtime error: " + e.message
                    runCatching {
                        sessions.append(sid, ChatMessage("assistant",
                            "[chat failed] " + (e.message ?: "internal error")))
                    }
                } finally {
                    running.set(false)
                    ChatSurfaceGate.release()
                }
            }
            true
        } catch (e: Exception) {
            lastError = "worker start error: " + e.message
            running.set(false)
            ChatSurfaceGate.release()
            false
        }
    }

    private fun execute(msg: String, useAgent: Boolean, sid: String) {
        lastError = null
        lastChat = System.currentTimeMillis()
        val provider = resolveProvider(sid)
            val history = sessions.load(sid).takeLast(31)
            sessions.append(sid, ChatMessage("user", msg))
            var reply: String
            if (useAgent) {
                sessions.append(sid, ChatMessage(
                    "agent", "agent run started (${if (provider == null) "L0 local" else "L7 " + provider.id})"))
                try {
                    val res = agentFactory().run(msg, workContext(), provider)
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
                    reply = client.complete(provider, messages)
                } catch (e: Exception) {
                    lastError = "provider error: " + e.message
                    reply = "[L7 attempt failed] " + e.message + " — check the provider base URL / key / " +
                        "model in the drawer → Plugins. The message was stored; retry when fixed."
                }
            }
            sessions.append(sid, ChatMessage("assistant", reply))
            onReply(reply)
    }

    @Synchronized
    fun ensureSession(): String {
        sessions.selectedId()?.let { sid -> activeSession = sid; return sid }
        activeSession?.let { sid ->
            if (sessions.get(sid) != null) {
                sessions.select(sid)
                return sid
            }
        }
        val sid = sessions.create("Chat", null)
        sessions.select(sid)
        activeSession = sid
        return sid
    }
}
