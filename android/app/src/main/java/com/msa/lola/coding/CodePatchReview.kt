package com.msa.lola.coding

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Local workspace patch review. Source is never executed and a write is never
 * performed without pressing Apply. An AI response must not be treated as a
 * verified patch until the user has reviewed the exact replacement text.
 */
@Composable
fun CodePatchReview(workspace: File, onAskAi: (String) -> Unit, draftStore: CodeDraftStore) {
    val scope = rememberCoroutineScope()
    val patcher = remember(workspace) { SafeCodePatch(workspace) }
    var relativePath by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var proposal by remember { mutableStateOf<SafeCodePatch.Proposal?>(null) }
    var receipt by remember { mutableStateOf<SafeCodePatch.Receipt?>(null) }
    var status by remember { mutableStateOf("Choose an imported file; preview before applying.") }
    var confirmApply by remember { mutableStateOf(false) }
    var confirmRollback by remember { mutableStateOf(false) }

    fun invalidate() { proposal = null; confirmApply = false }
    fun runPreview() {
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { patcher.propose(relativePath, replacement) } }
            result.onSuccess { proposal = it; status = "Preview ready — no changes written" }
                .onFailure { status = "Preview rejected: ${it.message}" }
        }
    }
    // Editor -> Review handoff: a draft sent from the Editor page pre-fills
    // both fields and auto-previews, so the user never copies by hand. The
    // draft is consumed (cleared) once a sent draft has been applied here, so
    // revisiting the page starts fresh rather than re-applying a stale draft.
    val pendingDraft = draftStore.current()
    LaunchedEffect(pendingDraft) {
        if (pendingDraft != null) {
            relativePath = pendingDraft.path
            replacement = pendingDraft.replacement
            invalidate()
            runPreview()
            status = "Draft received from Editor — previewed, nothing written."
        }
    }
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Patch Review · Local", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(relativePath, onValueChange = { relativePath = it; invalidate() },
            modifier = Modifier.fillMaxWidth(), label = { Text("Relative source path (e.g. Demo.kt)") },
            singleLine = true)
        OutlinedTextField(replacement, onValueChange = { replacement = it; invalidate() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 200.dp),
            label = { Text("Proposed complete replacement source") }, minLines = 3)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { runPreview() }, enabled = relativePath.isNotBlank()) { Text("Preview") }
            OutlinedButton(onClick = {
                onAskAi("Review a local code change for $relativePath. Provide a complete proposed replacement and explain risks. Do not claim the code was compiled or tested.")
            }) { Text("Ask AI") }
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
        proposal?.let { p ->
            Text("Original (SHA-256 ${p.oldSha256.take(12)}…)", style = MaterialTheme.typography.labelMedium)
            Surface(tonalElevation = 1.dp, shape = MaterialTheme.shapes.small) {
                Text(p.original.take(5000), Modifier.fillMaxWidth().heightIn(max = 140.dp)
                    .verticalScroll(rememberScrollState()).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("Proposed replacement", style = MaterialTheme.typography.labelMedium)
            Surface(tonalElevation = 1.dp, shape = MaterialTheme.shapes.small) {
                Text(p.replacement.take(5000), Modifier.fillMaxWidth().heightIn(max = 140.dp)
                    .verticalScroll(rememberScrollState()).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("Preview is limited to 5,000 characters per pane; the entire file is replaced on approval.",
                style = MaterialTheme.typography.labelSmall)
            if (p.original.length > 5000 || p.replacement.length > 5000) Text("Apply disabled: preview truncation would hide source. Use a complete diff viewer.", style = MaterialTheme.typography.labelSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { confirmApply = true }, enabled = p.original.length <= 5000 && p.replacement.length <= 5000) { Text("Review & Apply") }
                OutlinedButton(onClick = { proposal = null }) { Text("Reject") }
            }
        }
        receipt?.let {
            OutlinedButton(onClick = { confirmRollback = true }) { Text("Rollback last change") }
        }
    }
    if (confirmApply) AlertDialog(
        onDismissRequest = { confirmApply = false },
        title = { Text("Apply source replacement?") },
        text = { Text("This will replace the complete file in the local workspace. A backup will be created for rollback. No build or tests are run.") },
        confirmButton = {
            Button(onClick = {
                confirmApply = false
                val p = proposal ?: return@Button
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { patcher.applyApproved(p, true) } }
                    result.onSuccess { receipt = it; proposal = null; draftStore.clear(); status = "Applied locally. Tests NOT RUN." }
                        .onFailure { status = "Apply failed: ${it.message}" }
                }
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = { confirmApply = false }) { Text("Cancel") } },
    )
    if (confirmRollback) AlertDialog(
        onDismissRequest = { confirmRollback = false },
        title = { Text("Restore previous version?") },
        text = { Text("Rollback is refused if the file has changed since this patch.") },
        confirmButton = {
            Button(onClick = {
                confirmRollback = false
                val r = receipt ?: return@Button
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { patcher.rollback(r, true) } }
                    result.onSuccess { receipt = null; status = "Restored previous source." }
                        .onFailure { status = "Rollback failed: ${it.message}" }
                }
            }) { Text("Restore") }
        },
        dismissButton = { TextButton(onClick = { confirmRollback = false }) { Text("Cancel") } },
    )
}
