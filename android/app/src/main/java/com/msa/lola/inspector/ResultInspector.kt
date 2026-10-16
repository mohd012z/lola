package com.msa.lola.inspector

enum class InspectionDecision { ACCEPT, HOLD, REJECT }

data class EvidenceRecord(
    val sourceId: String,
    val locator: String,
    val verified: Boolean,
)

data class InspectionResult(
    val decision: InspectionDecision,
    val reasons: List<String>,
)

/** Deterministic validation; never trust an LLM's self-reported verification. */
class ResultInspector {
    fun inspect(
        output: String,
        requiresEvidence: Boolean,
        evidence: List<EvidenceRecord> = emptyList(),
    ): InspectionResult {
        if (output.isBlank()) return InspectionResult(InspectionDecision.REJECT, listOf("EMPTY_OUTPUT"))
        if (!requiresEvidence) return InspectionResult(InspectionDecision.ACCEPT, emptyList())
        if (evidence.isEmpty()) return InspectionResult(InspectionDecision.HOLD, listOf("EVIDENCE_MISSING"))
        if (evidence.any { it.sourceId.isBlank() || it.locator.isBlank() || !it.verified }) {
            return InspectionResult(InspectionDecision.HOLD, listOf("EVIDENCE_UNVERIFIED"))
        }
        return InspectionResult(InspectionDecision.ACCEPT, emptyList())
    }
}
