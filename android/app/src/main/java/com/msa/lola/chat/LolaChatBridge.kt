package com.msa.lola.chat

import com.msa.lola.engine.RoutingMode
import com.msa.lola.runtime.LolaRuntimeController

sealed interface ChatBridgeState {
    data object Idle : ChatBridgeState
    data object Loading : ChatBridgeState
    data object Stopped : ChatBridgeState
    data class Ready(val response: LolaResponseV1, val provider: String, val local: Boolean) : ChatBridgeState
    data class Failed(val message: String) : ChatBridgeState
}

/**
 * Thin live transport bridge over the P40 governing runtime controller. It
 * never fabricates a provider result. Until the full Python cognitive runtime
 * is ported/served to Android, generated provider text is explicitly marked
 * UNVERIFIED and is not presented as evidence.
 */
class LolaChatBridge(private val controller: LolaRuntimeController) {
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
     * P45 (thread P19E): stop the in-flight generation. Returns false when
     * nothing is running (a double-Stop is a no-op). The transport aborts the
     * connection; the session becomes CANCELLED.
     */
    fun stopCurrent(): Boolean = controller.stopCurrent()

    /** P45: cancel everything in flight — the screen-close / rotation path. */
    fun cancelAll() = controller.cancelAll()
}