package com.msa.lola.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun LolaChatScreen(response: LolaResponseV1, embedded: Boolean = false, onAction: (ActionUi) -> Unit = {}) {
    var showEvidence by remember { mutableStateOf(false) }
    var showFlow by remember { mutableStateOf(false) }
    Column(
        if (embedded) Modifier.fillMaxWidth().padding(4.dp)
        else Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!embedded) Text("LOLA", style = MaterialTheme.typography.headlineMedium)
        val b = response.breadcrumb
        if (b.task.isNotBlank()) {
            Text(listOf(b.project, b.focus, b.task, b.stage).filter { it.isNotBlank() }.joinToString(" › "),
                style = MaterialTheme.typography.labelMedium)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (response.answer.lead.isNotBlank()) Text(response.answer.lead, style = MaterialTheme.typography.bodyLarge)
                response.answer.sections.forEach { section ->
                    Text(section.title, style = MaterialTheme.typography.labelLarge)
                    Text(section.text)
                }
                Text("Evidence: ${response.answer.confidence}", style = MaterialTheme.typography.labelMedium)
            }
        }
        ActionRow("Next", response.followups, onAction)
        ActionRow("Recommended", response.recommendations, onAction)
        OutlinedButton(onClick = { showEvidence = !showEvidence }) { Text(if (showEvidence) "Hide evidence" else "Evidence") }
        if (showEvidence) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(response.evidence.state, style = MaterialTheme.typography.titleSmall)
                    if (response.evidence.evidenceIds.isEmpty()) Text("No verified evidence attached.")
                    response.evidence.evidenceIds.forEach { Text("• $it") }
                    if (response.evidence.needsRecheck) Text("Recheck required")
                    if (response.evidence.quarantined) Text("External material quarantined")
                    response.evidence.violations.forEach { Text("• $it") }
                }
            }
        }
        OutlinedButton(onClick = { showFlow = !showFlow }) { Text(if (showFlow) "Hide flow" else "Flow") }
        if (showFlow && response.safeFlow.isNotBlank()) Text(response.safeFlow, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ActionRow(title: String, actions: List<ActionUi>, onAction: (ActionUi) -> Unit) {
    if (actions.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleSmall)
    actions.forEach { action ->
        OutlinedButton(onClick = { onAction(action) }, modifier = Modifier.fillMaxWidth()) { Text(action.label) }
    }
}