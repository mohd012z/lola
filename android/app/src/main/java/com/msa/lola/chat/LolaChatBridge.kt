package com.msa.lola.chat

import com.msa.lola.engine.AgentEvent
import com.msa.lola.engine.RoutingMode
import com.msa.lola.runtime.LolaRuntimeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ChatBridgeState {
    data object Idle : ChatBridgeState
    data object Loading : ChatBridgeState
    data object Stopped : ChatBridgeState
    data class Ready(
        val response: LolaResponseV1,
        val provider: String,
        val local: Boolean,
        val agent: AgentInfo? = null,
    ) : ChatBridgeState
    data class Failed(val message: String) : ChatBridgeState
}

/**
 * Phase A: the agent run's provenance for the answer card — how the answer was
 * produced (cloud-orchestrated vs on-device fallback), how many rounds, and the
 * tool trace (each tool the cloud model requested, with truncated args).
 */
data class AgentInfo(
    val via: String,
    val status: String,
    val rounds: Int,
    val tools: List<String>,
)

/**
 * Thin live transport bridge over the P40 governing runtime controller. It
 * never fabricates a provider result. Until the full Python cognitive runtime
 * is ported/served to Android, generated provider text is explicitly marked
 * UNVERIFIED and is not presented as evidence.
 *
 * Conversation: the bridge now keeps a [history] of completed turns (the
 * on-screen chat log) and persists it through [historyStore] (DataStore) so a
 * relaunch RESUMES the conversation — Anam's "chat history persistence with
 * callback/resume". A new chat = clear history + reset the store. History is
 * LOCAL_ONLY (prompts + answer text + public labels; never a token).
 */
class LolaChatBridge(private val controller: LolaRuntimeController) {

    /** The on-screen conversation (newest last). Restored on resume. */
    var history: List<StoredTurn> = emptyList()
        private set

    /** Persisted across relaunch (DataStore). Null = in-memory only (JVM tests). */
    var historyStore: ChatHistoryStore? = null

    /**
     * The surface this bridge instance drives — the history it owns.
     * Independence (Anam: "chat/work chat/ai assistant/chat bubble must have
     * independency chat history"): every load/save/clear is keyed by this
     * surface id, and [recordTurn] STAMPS it onto the turn, so a bridge can
     * never leak a turn into another surface's history.
     */
    var surface: String = ChatSurface.CHAT.id

    /**
     * Multi-agent (Anam: "add multi agents/chat, can create 10 agents ...
     * select the capability professional type"): the roster store + the
     * currently selected agent. null = no agent → the prompt is sent
     * BYTE-IDENTICAL (agentPersonaPrompt). The screen owns the resolved
     * profile (roster is DataStore-backed, loaded as screen state).
     */
    var agentStore: AgentProfileStore? = null
    var selectedAgent: AgentProfile? = null

    /**
     * Resume: load THIS surface's stored conversation into [history] and
     * report whether there was anything to restore. Idempotent; safe to call
     * on every launch.
     */
    suspend fun resume(): Boolean {
        val store = historyStore ?: return false
        val saved = store.load(surface)
        history = saved
        return saved.isNotEmpty()
    }

    /** New chat: clear THIS surface's log + persisted store (other surfaces untouched). */
    suspend fun newChat() {
        history = emptyList()
        historyStore?.clear(surface)
    }

    /** Record a completed (or failed/stopped) turn + persist it (surface-stamped). */
    suspend fun recordTurn(turn: StoredTurn) {
        val stamped = turn.copy(surface = surface, agent = selectedAgent?.let { "${it.name} (${it.capability.label})" } ?: "")
        history = history + stamped
        historyStore?.save(surface, history)
    }

    /**
     * Phase A: live agent progress (round N / tool call / tool result). The
     * controller runs the agent off the main thread, so the bridge hops each
     * event back to the main thread before invoking this — the screen may
     * update Compose state directly from the callback. Null = no progress UI.
     */
    var onAgentEvent: ((AgentEvent) -> Unit)? = null

    suspend fun submit(prompt: String, mode: RoutingMode = RoutingMode.AUTO): ChatBridgeState {
        val clean = prompt.trim()
        if (clean.isEmpty()) return ChatBridgeState.Failed("Enter a message.")
        return try {
            // Multi-agent: the selected professional persona is prepended
            // HERE (null agent => byte-identical pre-multi-agent prompt).
            val answer = controller.submit(agentPersonaPrompt(selectedAgent, clean), mode)
            val result = answer.result
            ChatBridgeState.Ready(
                response = LolaResponseV1(
                    breadcrumb = TaskBreadcrumb("LOLA", "Live Chat", clean.take(72), "ANSWER"),
                    answer = RefinedAnswerUi(
                        lead = result.text,
                        sections = emptyList(),
                        confidence = result.evidenceState,
                    ),
                    evidence = EvidenceUi(
                        state = result.evidenceState,
                        evidenceIds = result.provenance,
                        needsRecheck = result.needsRecheck,
                        // P47: a partial (claim-level) contradiction quarantines too.
                        quarantined = result.evidenceState == "CONTRADICTION" ||
                            result.evidenceState == "CONTRADICTION_PARTIAL",
                    ),
                    safeFlow = "Live provider: ${result.provider}\nProvenance: ${result.provenance.joinToString(", ")}\nEvidence state: ${result.evidenceState}",
                ),
                provider = result.provider,
                local = result.local,
            )
        } catch (t: Throwable) {
            ChatBridgeState.Failed(t.message ?: "No AI provider available")
        }
    }

    /**
     * Phase A — agent mode: the cloud orchestrates with lola's real tools
     * (local_answer -> on-device engine, recall -> conversation memory).
     *
     * The whole run is wrapped in `withContext(Dispatchers.Default)`: the
     * brain's `local_answer` handler bridges the suspend GGUF engine with
     * runBlocking, so an on-device inference call MUST NOT happen on the main
     * thread (ANR). Stop/cancelAll still work — the controller owns the
     * per-request token exactly as for [submit].
     */
    suspend fun submitAgent(prompt: String): ChatBridgeState {
        val clean = prompt.trim()
        if (clean.isEmpty()) return ChatBridgeState.Failed("Enter a message.")
        return try {
            val answer = withContext(Dispatchers.Default) {
                controller.submitAgent(agentPersonaPrompt(selectedAgent, clean)) { event ->
                    // Hop to main before touching UI state (the agent run fires
                    // these from the Default dispatcher). Only when a UI
                    // callback is wired — a null callback keeps the run
                    // off the main dispatcher entirely.
                    onAgentEvent?.let { cb -> withContext(Dispatchers.Main) { cb(event) } }
                }
            }
            val res = answer.result
            val trace = res.toolCalls.map { "${it.name}(${it.arguments.take(60)})" }
            ChatBridgeState.Ready(
                response = LolaResponseV1(
                    breadcrumb = TaskBreadcrumb("LOLA", "Live Chat", clean.take(72), "AGENT"),
                    answer = RefinedAnswerUi(
                        lead = res.text,
                        sections = emptyList(),
                        confidence = "${res.status} • via ${res.via} • ${res.rounds} rounds",
                    ),
                    evidence = EvidenceUi(
                        state = "AGENT",
                        evidenceIds = trace,
                        needsRecheck = res.status != "DONE",
                    ),
                    safeFlow = "Agent: via ${res.via}\nRounds: ${res.rounds}\nTools: ${if (trace.isEmpty()) "none" else trace.joinToString(", ")}",
                ),
                provider = "agent-${res.via}",
                local = res.via == "local",
                agent = AgentInfo(res.via, res.status, res.rounds, trace),
            )
        } catch (t: Throwable) {
            ChatBridgeState.Failed(t.message ?: "Agent unavailable")
        }
    }

    /**
     * P45 (thread P19E): stop the in-flight generation. Returns false when
     * nothing is running (a double-Stop is a no-op). The transport aborts the
     * connection; the session becomes CANCELLED.
     */
    fun stopCurrent(): Boolean = controller.stopCurrent()

    /** P45: cancel everything in flight — the screen-close / rotation path. */
    fun cancelAll() = controller.cancelAll()
}
