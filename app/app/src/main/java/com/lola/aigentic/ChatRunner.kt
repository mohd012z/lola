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
    val newSessionWorkId: () -> String? = { null },
    val localWorkSearch: (String, String?) -> String = { _, _ -> "[LOCAL DOCUMENT SEARCH] Unavailable" },
    val localInference: LocalInference = UnavailableLocalInference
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
        newWorkId: String? = newSessionWorkId(),
        allowFileContentEgress: Boolean = false,
        allowLegacyHistoryEgress: Boolean = false,
        expectedProvider: Provider? = null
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
            synchronized(runLock) {
                busy = false
                admittedRequests.decrementAndGet()
            }
            Thread.currentThread().interrupt()
            lastError = "request cancelled while waiting"
            return
        }
        try {
            lastError = null
            lastChat = System.currentTimeMillis()
            val sid = ensureSessionForRequest(selectedSession, newWorkId)
            val isLocalSearch = msg.equals("/search-work", ignoreCase = true) || msg.startsWith("/search-work ", ignoreCase = true)
            val resolvedProvider = if (isLocalSearch) null else resolveProviderForSession(sid)
            // A native egress confirmation binds to the entire provider
            // configuration, not merely its ID. A changed URL, key or model
            // must fail closed before any network request is attempted.
            val provider = if (expectedProvider == null ||
                resolvedProvider == expectedProvider) resolvedProvider else null
            val history = sessions.load(sid).takeLast(31)
            // Offline user prompts were previously indistinguishable from
            // cloud-approved history and could be replayed after enabling
            // a provider. Keep newly offline-origin prompts local-only.
            sessions.append(sid, ChatMessage(
                if (provider == null) "user_local" else "user_cloud", msg))
            var reply: String
            // Persist local-only agent observations with a non-cloud history
            // role. Otherwise a later ordinary chat can replay denied file
            // excerpts as "assistant" context to an enabled provider.
            // Only verified new cloud responses become eligible for cloud
            // history. Old assistant entries have unknown provenance.
            var replyRole = "assistant_local"
            if (isLocalSearch) {
                val query = msg.substringAfter(" ", "").trim()
                reply = if (query.isBlank()) "[LOCAL DOCUMENT SEARCH] Usage: /search-work search terms"
                else try { localWorkSearch(query, sessions.get(sid)?.workId) }
                catch (_: Exception) { "[LOCAL DOCUMENT SEARCH] Search failed locally." }
            } else if (useAgent) {
                sessions.append(sid, ChatMessage(
                    "agent", "agent run started (${if (provider == null) "L0 local" else "L7 " + provider.id})"))
                try {
                    val planningContext = ChatHistoryPrivacy.agentPlanningContext(
                        workContext, provider != null, allowFileContentEgress)
                    val res = agentFactory().run(
                        msg, planningContext, provider, allowFileContentEgress)
                    // Every agent response derives from local-tool observations.
                    // Even if cloud summarization was explicitly approved ONCE,
                    // its returned summary must not enter later cloud history.
                    replyRole = "assistant_local"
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
            } else if (provider == null && localInference.isReady()) {
                reply = try {
                    localInference.generate(msg)
                } catch (e: Exception) {
                    lastError = "local inference failed (${e.javaClass.simpleName})"
                    "[LOCAL INFERENCE FAILED] Model generation unavailable. No network fallback was attempted."
                }
            } else if (provider == null) {
                reply = "[L0 · no provider enabled] LOLA is running offline deterministic tools, " +
                    "not a language model. No GGUF download is needed. To get real model replies, " +
                    "open ☰ → Providers, configure an OpenAI-compatible endpoint, and explicitly " +
                    "enable it. External API calls may have quotas or charges. " +
                    "Your message was saved locally for your chat history."
            } else {
                val messages = buildList {
                    add(ChatMessage("system", template()))
                    // Legacy entries can contain offline-only data. Exclude
                    // them unless this ONE request was explicitly approved.
                    history.forEach { prior ->
                        val wireRole = ChatHistoryPrivacy.cloudRole(
                            prior.role, prior.content, allowLegacyHistoryEgress)
                        if (wireRole != null) add(ChatMessage(wireRole, prior.content))
                    }
                    add(ChatMessage("user", msg))
                }
                try {
                    reply = client.complete(provider, messages)
                    replyRole = "assistant_cloud"
                } catch (e: Exception) {
                    lastError = "provider request failed (${e.javaClass.simpleName})"
                    reply = "[L7 attempt failed] Provider request failed. Check the provider base URL, " +
                        "credentials and model in Plugins. The message was stored; retry when fixed."
                }
            }
            sessions.append(sid, ChatMessage(replyRole, reply))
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
            synchronized(runLock) {
                busy = false
                admittedRequests.decrementAndGet()
            }
            processRunLock.unlock()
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
