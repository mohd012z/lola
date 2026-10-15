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
 * Separate editing page. Never writes automatically: edits must be reviewed
 * and approved in the Review page. No source execution or network operations.
 */
@Composable
fun CodeSourceEditor(workspace: File, onAskAi: (String) -> Unit, draftStore: CodeDraftStore, onSendToReview: () -> Unit) {
    val scope = rememberCoroutineScope()
    var selectedPath by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var edited by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Open a workspace file to edit locally.") }
    var dirty by remember { mutableStateOf(false) }
    val patcher = remember(workspace) { SafeCodePatch(workspace) }
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Source Editor · Draft Only", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(selectedPath, onValueChange = { selectedPath = it; source = ""; edited = ""; dirty = false },
            modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Relative source file path") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { patcher.propose(selectedPath, "").original } }
                    result.onSuccess { source = it; edited = it; dirty = false; status = "Loaded. Changes are not saved automatically." }
                        .onFailure { status = "Open failed: ${it.message}" }
                }
            }, enabled = selectedPath.isNotBlank()) { Text("Open") }
            OutlinedButton(onClick = {
                onAskAi("Assist with ${selectedPath}. Suggest an explanation or safe change. Do not assume unprovided source or claim tests passed.")
            }, enabled = selectedPath.isNotBlank()) { Text("Ask AI") }
        }
        OutlinedTextField(
            value = edited,
            onValueChange = { edited = it; dirty = edited != source },
            label = { Text("Edit source · unsaved draft") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 480.dp),
            enabled = source.isNotEmpty() || status.startsWith("Loaded."),
            minLines = 8,
        )
        if (dirty) Text("Unsaved draft. Send it to the Review page to preview and approve.", style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { edited = source; dirty = false }, enabled = dirty) { Text("Discard draft") }
            OutlinedButton(onClick = {
                onAskAi("Review this proposed change for ${selectedPath}. Original source:\n${source.take(5000)}\nProposed source:\n${edited.take(5000)}\nExplain risks and propose tests. Do not claim execution.")
            }, enabled = dirty) { Text("Review with AI") }
            Button(onClick = {
                if (selectedPath.isNotBlank()) {
                    draftStore.submit(selectedPath, edited)
                    onSendToReview()
                }
            }, enabled = dirty && selectedPath.isNotBlank()) { Text("Send to Review") }
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
