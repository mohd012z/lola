package com.msa.lola.coding

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Offline, read-only code explorer. The AI handoff is explicit and uses the existing chat. */
@Composable
fun OfflineCodingWorkspace(onAskAi: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val root = remember { File(context.filesDir, "coding-workspace") }
    var query by remember { mutableStateOf("") }
    var activePage by remember { mutableStateOf("Files") }
    var status by remember { mutableStateOf("Select source files to import locally") }
    var index by remember { mutableStateOf<CodeIndex?>(null) }
    // Editor -> Review draft handoff, owned at the workspace level so a draft
    // survives the page switch (the pages share it; see CodeDraftStore).
    val draftStore = remember { CodeDraftStore() }
    val allowed = remember { setOf("kt","kts","java","py","js","ts","tsx","jsx","c","h","cpp","hpp","rs","go","swift","html","css","json","xml","yaml","yml","toml","md","sql","sh","gradle") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            status = "Importing..."
            status = withContext(Dispatchers.IO) {
                runCatching {
                    root.mkdirs()
                    var count = 0
                    for (uri in uris.take(100)) {
                        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        } ?: continue
                        if (!name.matches(Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,99}"))) continue
                        if (name.lowercase() in setOf("local.properties","google-services.json","secrets.properties","credentials.json")) continue
                        if (name.substringAfterLast('.', "").lowercase() !in allowed) continue
                        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (out.size() + n > 1_000_000) error("File too large: $name")
                                out.write(buffer, 0, n)
                            }
                            out.toByteArray()
                        } ?: continue
                        File(root, name).writeBytes(bytes)
                        count++
                    }
                    "Imported $count source files"
                }.getOrElse { "Import error: ${it.message}" }
            }
            index = withContext(Dispatchers.IO) { OfflineCodeIndexer().scan(root, query) }
        }
    }
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Code Workspace · Offline", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import") }
            OutlinedButton(onClick = {
                scope.launch { index = withContext(Dispatchers.IO) { root.mkdirs(); OfflineCodeIndexer().scan(root, query) } }
            }) { Text("Search") }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("Files", "Editor", "Review").forEachIndexed { position, page ->
                SegmentedButton(
                    selected = activePage == page,
                    onClick = { activePage = page },
                    shape = SegmentedButtonDefaults.itemShape(position, 3),
                    label = { Text(page) },
                )
            }
        }
        when (activePage) {
            "Editor" -> CodeSourceEditor(root, onAskAi, draftStore) { activePage = "Review" }
            "Review" -> CodePatchReview(root, onAskAi, draftStore)
            else -> {
        Text(status, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = query, onValueChange = { query = it },
            label = { Text("Find symbol or text") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Text("${index?.files?.size ?: 0} files · ${index?.hits?.size ?: 0} hits",
            style = MaterialTheme.typography.labelSmall)
        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
            index?.hits?.forEach { hit ->
                TextButton(onClick = {
                    onAskAi("Explain or improve this code, show a safe patch. ${hit.path}:${hit.line}: ${hit.excerpt}")
                }) { Text("${hit.path}:${hit.line}  ${hit.excerpt.take(70)}") }
            }
            if (index?.hits?.isEmpty() != false) index?.files?.take(20)?.forEach { file ->
                TextButton(onClick = {
                    onAskAi("Help with ${file.path}. Ask me for the relevant code; do not assume file contents.")
                }) { Text(file.path) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Explain","Fix bug","Refactor","Tests").forEach { action ->
                TextButton(onClick = {
                    val hit = index?.hits?.firstOrNull()
                    onAskAi("$action: ${hit?.let { "${it.path}:${it.line} ${it.excerpt}" } ?: "Ask me to select code."} Provide a proposed diff, not unverified claims.")
                }) { Text(action) }
            }
        }
            }
        }
    }
}
