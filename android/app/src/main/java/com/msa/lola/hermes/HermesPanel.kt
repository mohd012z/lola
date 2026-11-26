package com.msa.lola.hermes

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.IOException

/** Explicit local-only inspection. Never routes extracted data to a provider. */
@Composable
fun HermesPanel(enabled: Boolean) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var reports by remember { mutableStateOf<List<HermesInspector.Report>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && enabled && job?.isActive != true) {
            visible = true; reports = emptyList(); query = ""; status = "Inspecting locally..."
            job = scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        resolver.openInputStream(uri)?.use { input ->
                            HermesInspector.inspect(input) { context.ensureActive() }
                        } ?: throw IOException("Unable to open selected file")
                    }
                    reports = result; status = "Local inspection complete"
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { status = "Inspection failed: " + (e.message ?: "unknown").take(200) }
            }
        }
    }
    OutlinedButton(enabled = enabled && job?.isActive != true, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Hermes • Offline") }
    if (visible) {
        val close = { job?.cancel(); visible = false; reports = emptyList(); Unit }
        AlertDialog(onDismissRequest = close, title = { Text("Hermes Inspector") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(status)
                    Text("Read-only. Version 94 extraction experimental; checksum and authentic compiler compatibility unverified.")
                    if (reports.any { it.decoded }) OutlinedTextField(value = query, onValueChange = { query = it.take(100) }, label = { Text("Search strings") })
                    SelectionContainer {
                        Column {
                            for (r in reports) {
                                Text(r.entry.take(160) + " • HBC " + r.version + " • " + r.bytes + " bytes")
                                if (!r.decoded) Text("Version detected; layout unsupported.")
                                else {
                                    Text("Strings: " + r.strings.size + " • declared functions: " + r.functions)
                                    r.strings.asSequence().filter { query.isBlank() || it.contains(query, ignoreCase = true) }.take(30).forEach { Text(it.take(250)) }
                                    Text("Key and value buffers are independent; offsets relative to each buffer.")
                                    r.keys.take(20).forEach { Text("Key @" + it.payloadOffset + ": " + it.value.toString().take(100)) }
                                    r.values.take(20).forEach { Text("Value @" + it.payloadOffset + ": " + it.value.toString().take(100)) }
                                }
                            }
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = close) { Text(if (job?.isActive == true) "Cancel" else "Close") } })
    }
}
