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
    /** Work binding for a newly created chat, evaluated under the run lock. */
    val newSessionWorkId: () -> String? = { null }
) {
    companion object {
        // Main activity, assistant panel and overlay are separate runners
        // sharing process-local stores. Serialize actual chat execution so
        // their history reads and appends do not overlap.
        private val processRunLock = java.util.concurrent.locks.ReentrantLock(true)
        // Count admitted requests, including those waiting for processRunLock.
        // A lock-only check misses the interval between admission and lock().
        private val admittedRequests = java.util.concurrent.atomic.AtomicInteger(0)
        // Atomicity boundary shared by all surfaces: a session mutation must
        // finish before a new run is admitted, or wait until every run ends.
        private val admissionGuard = Any()

        /** Session-changing UI actions must not mutate a log in use by any surface. */
        fun isAnyRequestRunning(): Boolean = admittedRequests.get() > 0

        /**
         * Execute a session mutation iff no request has been admitted.
         * Checking isAnyRequestRunning() separately is insufficient: a new
         * overlay/assistant request can be admitted between check and mutation.
         * Keep the action short; it runs while holding the admission monitor.
         */
        fun <T> mutateIfIdle(fallback: T, action: () -> T): T =
            synchronized(admissionGuard) {
                if (admittedRequests.get() > 0) fallback else action()
            }

    }

    class ChatError(msg: String) : Exception(msg)

    @Volatile var activeSession: String? = null
    @Volatile var busy = false
        private set
    private val runLock = Any()
    @Volatile var lastError: String? = null
    @Volatile var lastChat = 0L

    /** The provider this runner would use right now (session-bound or global). */
    fun resolveProvider(): Provider? = resolveProviderForSession(activeSession)

    private fun resolveProviderForSession(sessionId: String?): Provider? =
        ProviderRoutingPolicy.resolve(
            store.list(),
            sessionId?.let { sid -> sessions.get(sid)?.providerId },
        )

    /** Blocking chat. Call from a worker thread (never the UI thread). */
    fun run(
        text: String,
        useAgent: Boolean,
        selectedSession: String? = activeSession,
        newWorkId: String? = newSessionWorkId()
    ) {
        val msg = text.trim()
        if (msg.isEmpty()) return
        // Snapshot the selected session at admission. A later UI/overlay
        // selection change must not redirect this queued request's history.
        synchronized(admissionGuard) {
            synchronized(runLock) {
                if (busy) return
                busy = true
                admittedRequests.incrementAndGet()
            }
        }
        // Acquire interruptibly: cancellation while queued must not leave the
        // runner permanently busy or its process admission count inflated.
        try {
            processRunLock.lockInterruptibly()
        } catch (_: InterruptedException) {
            synchronized(admissionGuard) {
                synchronized(runLock) {
                    busy = false
                    admittedRequests.decrementAndGet()
                }
            }
            Thread.currentThread().interrupt()
            lastError = "request cancelled while waiting"
            return
        }
        try {
            lastError = null
            lastChat = System.currentTimeMillis()
            val sid = ensureSessionForRequest(selectedSession, newWorkId)
            val provider = resolveProviderForSession(sid)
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
                    lastError = "agent failed (${e.javaClass.simpleName})"
                    reply = "[agent failed] The agent encountered an error. Check the configured provider and retry."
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
                    lastError = "provider request failed (${e.javaClass.simpleName})"
                    reply = "[L7 attempt failed] Provider request failed. Check the provider base URL, " +
                        "credentials and model in Plugins. The message was stored; retry when fixed."
                }
            }
            sessions.append(sid, ChatMessage("assistant", reply))
            // UI callbacks are observers, not part of persistence. A broken
            // callback must not turn a successful reply into a failed request.
            try {
                onReply(reply)
            } catch (_: Exception) {
                lastError = "reply observer failed"
            }
        } finally {
            // Clear the admission count before releasing the process lock;
            // the next queued request remains counted throughout handoff.
            // Publish idle only after releasing execution ownership. The
            // admission monitor makes this transition atomic with UI mutations
            // and with admission from another runner surface.
            synchronized(admissionGuard) {
                processRunLock.unlock()
                synchronized(runLock) {
                    busy = false
                    admittedRequests.decrementAndGet()
                }
            }
        }
    }

    fun ensureSession(): String = ensureSessionForRequest(activeSession, newSessionWorkId())

    private fun ensureSessionForRequest(requested: String?, workId: String?): String {
        requested?.let { sid -> if (sessions.get(sid) != null) return sid }
        val sid = sessions.create("Chat", workId)
        // Don't steal UI selection if it was changed while waiting.
        if (activeSession == requested) activeSession = sid
        return sid
    }
}
