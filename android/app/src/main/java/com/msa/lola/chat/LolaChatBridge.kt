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
    data class OfflineWorkResults(val text: String) : ChatBridgeState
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
 */
class LolaChatBridge(private val controller: LolaRuntimeController) {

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
            val answer = controller.submit(clean, mode)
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
                controller.submitAgent(clean) { event ->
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
     * MSEEPE is a bounded research/coding/summary agent persona using the existing
     * audited agent runtime. It does not grant filesystem or shell permissions.
     * Cloud orchestration is possible: never include private files without consent.
     */
    suspend fun submitMseepee(task: String): ChatBridgeState {
        val clean = task.trim()
        if (clean.isEmpty()) return ChatBridgeState.Failed("Enter a MSEEPE task.")
        val instruction = """You are MSEEPE, LOLA's coding, research and work-summary assistant.
Use only tools actually available in this session. Never claim to have edited files,
executed tests, accessed documents, or completed deployments without tool evidence.
For coding tasks, provide a reviewable plan, code or patch proposal, tests and limitations.
Do not modify files, execute commands, contact external services or deploy without
explicit user approval and an authorized tool.
For summary tasks, distinguish observed facts from assumptions and missing evidence.
Report using PLAN, IMPLEMENTED, VERIFIED, PENDING. User task:
""" + clean
        return submitAgent(instruction)
    }

    /**
     * Explicitly invoked specialist. Uses the existing bounded agent runtime,
     * not an independent unrestricted tool executor. Cloud routing may occur
     * according to the configured provider; UI must disclose that before Run.
     */
    suspend fun submitSpecialist(specialist: LolaSpecialist, task: String): ChatBridgeState {
        val clean = task.trim()
        if (clean.isEmpty()) return ChatBridgeState.Failed("Enter a specialist task.")
        val instruction = """You are LOLA's ${specialist.title} specialist.
Role: ${specialist.instruction}
Only use tools that are actually available and authorized. Do not claim
execution, tests, source access or deployment without evidence.
Do not send private files to a remote provider without explicit consent.
Return FACT, EVIDENCE, UNKNOWN, NEXT ACTION. User request:
""" + clean
        return submitAgent(instruction)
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
