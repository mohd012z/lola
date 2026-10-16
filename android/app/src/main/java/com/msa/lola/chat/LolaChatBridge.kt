package com.msa.lola.chat

import com.msa.lola.engine.AgentEvent
import com.msa.lola.engine.RoutingMode
import com.msa.lola.engine.Cancelled
import com.msa.lola.engine.ProviderFailure
import com.msa.lola.engine.LocalPreferred
import com.msa.lola.observer.TaskEvent
import com.msa.lola.inspector.InspectionResult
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
        val inspection: InspectionResult? = null,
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
    /** Never exposes prompt contents, document text or tool arguments. */
    fun diagnostics(): List<TaskEvent> = controller.taskEvents()
    fun taskDiagnostics(id: String): List<TaskEvent> = controller.taskEvents(id)

    private fun friendlyFailure(t: Throwable): ChatBridgeState = when (t) {
        is Cancelled -> ChatBridgeState.Stopped
        is java.util.concurrent.CancellationException -> throw t // Respect the Android lifecycle.
        is LocalPreferred -> ChatBridgeState.Failed("This request needs local processing. Load an offline model or explicitly choose a different routing mode.")
        is ProviderFailure -> ChatBridgeState.Failed("Provider unavailable: ${t.kind}. Check provider settings or try local mode.")
        else -> ChatBridgeState.Failed("LOLA could not complete the request. Check Diagnostics for the task status.")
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
            // GGUF invokes blocking JNI; never execute it on the Compose UI dispatcher.
            val answer = withContext(Dispatchers.Default) { controller.submit(clean, mode) }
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
                inspection = answer.inspection,
            )
        } catch (t: Throwable) {
            friendlyFailure(t)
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
            val trace = res.toolCalls.map { it.name } // Tool arguments may include private data.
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
                inspection = answer.inspection,
            )
        } catch (t: Throwable) {
            friendlyFailure(t)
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
