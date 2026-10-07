package com.msa.lola.chat

import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.IntelligenceRouter
import com.msa.lola.engine.RoutingMode

sealed interface ChatBridgeState {
    data object Idle : ChatBridgeState
    data object Loading : ChatBridgeState
    data class Ready(val response: LolaResponseV1, val provider: String, val local: Boolean) : ChatBridgeState
    data class Failed(val message: String) : ChatBridgeState
}

/**
 * Thin live transport bridge. It never fabricates a provider result.
 * Until the full Python cognitive runtime is ported/served to Android, generated
 * provider text is explicitly marked UNVERIFIED and is not presented as evidence.
 */
class LolaChatBridge(private val router: IntelligenceRouter) {
    suspend fun submit(prompt: String, mode: RoutingMode = RoutingMode.AUTO): ChatBridgeState {
        val clean = prompt.trim()
        if (clean.isEmpty()) return ChatBridgeState.Failed("Enter a message.")
        return try {
            val result = router.generate(GenerateRequest(prompt = clean), mode)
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
                        quarantined = result.evidenceState == "CONTRADICTION",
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
}
