package com.msa.lola.chat

data class TaskBreadcrumb(
    val project: String = "",
    val focus: String = "",
    val task: String = "",
    val stage: String = "",
)

data class AnswerSection(val title: String, val text: String, val required: Boolean = true)

data class RefinedAnswerUi(
    val lead: String,
    val sections: List<AnswerSection>,
    val confidence: String,
)

data class ActionUi(
    val id: String,
    val label: String,
    val intent: String,
    val subject: String,
)

data class EvidenceUi(
    val state: String,
    val evidenceIds: List<String> = emptyList(),
    val needsRecheck: Boolean = false,
    val quarantined: Boolean = false,
    val violations: List<String> = emptyList(),
)

data class LolaResponseV1(
    val schemaVersion: String = "lola.response.v1",
    val breadcrumb: TaskBreadcrumb,
    val answer: RefinedAnswerUi,
    val followups: List<ActionUi> = emptyList(),
    val recommendations: List<ActionUi> = emptyList(),
    val evidence: EvidenceUi,
    val safeFlow: String = "",
) {
    init { require(schemaVersion == "lola.response.v1") }
}
