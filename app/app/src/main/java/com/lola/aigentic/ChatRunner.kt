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
    val localOnly: () -> Boolean = { false },
    val localSelected: () -> Boolean = { false },
    val localAnswer: ((String, List<ChatMessage>, String) -> String)? = null,
    val brain:BrainMemory?=null,
    val crossOnlineRecall:()->Boolean={false},
    val knowledge:KnowledgeAccess?=null
) {
    private val archiveBrain=brain?:BrainMemory(listOf(BrainMemory.Archive("chat",sessions)))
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
                ?.let { pid -> return store.get(pid) }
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
            val provider = if (offline) null else resolveProvider()
            val history = sessions.recent(sid)
            var reply: String
            val localRoute = offline || (provider == null && localSelected())
            val scope=sessions.get(sid)?.workId
            val invocation=runCatching{knowledge?.invocation(msg)}
            val profile=invocation.getOrNull()
            val query=profile?.request?:msg
            val blockedPrivate=!localRoute&&!KnowledgeRouting.isCommand(msg)&&!BrainMemory.isCommand(msg)&&(KnowledgeRouting.privateAttachment(msg)||(useAgent&&scope!=null&&FastContext.wantsEvidence(msg)))
            val command=if(blockedPrivate)"[LOCAL access] Select Local Only to inspect or attach private workspace files. No files were sent to the provider." else archiveBrain.command(msg,"chat",sid)?:knowledge?.command(msg,scope)
                ?:invocation.exceptionOrNull()?.let{"[AGENT PROFILE] "+it.message}
                ?:if(KnowledgeRouting.isCommand(msg)&&knowledge==null)"[KNOWLEDGE] Unavailable in this runtime" else ExactCalculator.answer(msg)
            val memory=if(command==null&&(localRoute||provider!=null)&&(profile==null||localRoute))runCatching{
                val old=archiveBrain.context(query,"chat",sid,online=!localRoute,crossOnline=crossOnlineRecall())
                KnowledgeRouting.merge(old,if(localRoute)knowledge?.context(query,scope).orEmpty()else "")
            }.onFailure { lastError="Memory lookup: "+it.message }.getOrDefault("") else ""
            val augmented=if(memory.isBlank())history else history+ChatMessage("memory",memory)
            val direct=FastContext.direct(msg)||(memory.isNotBlank()&&BrainMemory.reuseIntent(msg))
            sessions.append(sid, ChatMessage("user", msg, localOnly=localRoute||command!=null||profile!=null||provider==null))
            if(command!=null) {
                reply=command
            } else if(profile!=null){
                reply=if(!localRoute)"[AGENT PROFILE] Select Local Only and an imported GGUF to run a custom agent." else try{
                    localAnswer?.invoke(profile.request,augmented,KnowledgeRouting.template(template(),profile))?:error("Local GGUF engine unavailable")
                }catch(e:Exception){"[LOCAL error] "+e.message}
            } else if (localRoute && (!useAgent || direct)) {
                reply = try {
                    localAnswer?.invoke(msg, augmented, template()) ?: error("Local GGUF engine unavailable")
                } catch (e: Exception) {
                    lastError = "local GGUF: " + e.message
                    "[LOCAL error] " + e.message
                }
            } else if(useAgent&&provider!=null&&!localRoute&&scope!=null&&FastContext.wantsEvidence(msg)){
                reply="[LOCAL access] Select Local Only to inspect private workspace files. No files were sent to the provider."
            } else if (useAgent && !direct && (localRoute||provider==null)) {
                sessions.append(sid, ChatMessage(
                    "agent", "agent run started (${if (localRoute) "GGUF local" else if (provider == null) "L0 local" else "L7 " + provider.id})"))
                try {
                    val localModel: ((String) -> String)? = if (localRoute) { prompt ->
                        localAnswer?.invoke(prompt, emptyList(), template()) ?: error("Local GGUF engine unavailable")
                    } else null
                    val res = agentFactory().runWithMemory(msg, workContext(), provider, memory, localModel)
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
                    addAll(ConversationContext.history(history))
                    if(memory.isNotBlank())add(ChatMessage("user",memory))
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
            sessions.append(sid, ChatMessage("assistant",reply,localOnly=localRoute||command!=null||profile!=null||provider==null))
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
