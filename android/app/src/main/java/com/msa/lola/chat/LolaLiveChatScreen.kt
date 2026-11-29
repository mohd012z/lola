package com.msa.lola.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import com.msa.lola.work.OfflineWorkIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.security.SecretStore
import com.msa.lola.settings.LolaProviderSettingsScreen
import androidx.compose.ui.unit.dp
import com.msa.lola.engine.RoutingMode
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job

@Composable
fun LolaLiveChatScreen(
    bridge: LolaChatBridge,
    modelLoader: AndroidModelLoader,
    configRepo: ProviderConfigRepository,
    secrets: SecretStore,
    factory: ProviderFactory,
) {
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        LolaProviderSettingsScreen(configRepo, secrets, factory) { showSettings = false }
        return
    }
    var prompt by remember { mutableStateOf("") }
    var state: ChatBridgeState by remember { mutableStateOf(ChatBridgeState.Idle) }
    var stopRequested by remember { mutableStateOf(false) }
    var sendEpoch by remember { mutableStateOf(0L) }
    var sendJob by remember { mutableStateOf<Job?>(null) }
    var mode by remember { mutableStateOf(RoutingMode.AUTO) }
    // Phase A: agent mode — the cloud orchestrates with lola's real tools
    // (local_answer -> on-device engine, recall -> memory). When on, sending
    // routes to bridge.submitAgent and the routing chips below are ignored.
    var agentMode by remember { mutableStateOf(false) }
    var mseepeeMode by remember { mutableStateOf(false) }
    var specialistMenu by remember { mutableStateOf(false) }
    // Phase A: live agent progress line ("agent • round 2 • calling local_answer").
    var agentProgress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val workIndex = remember { OfflineWorkIndex(context.contentResolver, java.io.File(context.filesDir, "mseepee-work")) }
    var workStatus by remember { mutableStateOf("No offline folder indexed") }
    var folderBusy by remember { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !folderBusy && state !is ChatBridgeState.Loading) {
            folderBusy = true
            scope.launch {
                workStatus = "Indexing offline folder…"
                try {
                    val result = withContext(Dispatchers.IO) { workIndex.importTree(uri) }
                    workStatus = "Indexed ${result.indexed} text/code files; skipped ${result.skipped}"
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { workStatus = "Index failed: ${e.message ?: "unknown"}" }
                finally { folderBusy = false }
            }
        }
    }
    val fileLibrary = remember { com.msa.lola.work.OfflineFileLibrary(java.io.File(context.noBackupFilesDir, "offline-file-library")) }
    var fileStatus by remember { mutableStateOf("Import text, code, images or PDF (OCR: first 8 pages)") }
    var fileBusy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && !fileBusy && !folderBusy && state !is ChatBridgeState.Loading) {
            fileBusy = true
            scope.launch {
                try {
                    fileStatus = withContext(Dispatchers.IO) {
                        val jobContext = kotlin.coroutines.coroutineContext
                        var added = 0; var duplicate = 0; var skipped = 0; var ocrAttempts = 0; var ocrAdded = 0; var limited = 0; var ocrPages = 0
                        for (uri in uris.take(20)) {
                            jobContext.ensureActive()
                            try {
                                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                    if (it.moveToFirst()) it.getString(0) else null
                                } ?: "unknown"
                                val kind = com.msa.lola.work.OcrImportPolicy.kind(name, context.contentResolver.getType(uri))
                                val ok = if (kind != null) {
                                    if (ocrAttempts >= 3) { skipped++; continue }
                                    ocrAttempts++
                                    val result = com.msa.lola.work.LocalOcrImporter.extract(context, uri, name, kind) { jobContext.ensureActive() }
                                    val saved = fileLibrary.add(result.label, result.body.byteInputStream()) { jobContext.ensureActive() }
                                    if (saved) { ocrAdded++; ocrPages += result.scannedPages; if (result.totalPages > result.scannedPages) limited++ }
                                    saved
                                } else context.contentResolver.openInputStream(uri)?.use { input ->
                                    fileLibrary.add(name, input) { jobContext.ensureActive() }
                                } ?: error("Cannot read file")
                                if (ok) added++ else duplicate++
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { skipped++ }
                        }
                        "Added $added • duplicate $duplicate • skipped ${skipped + (uris.size - 20).coerceAtLeast(0)} • ${fileLibrary.count()} stored • OCR $ocrAdded documents/$ocrPages pages; $limited capped PDFs"
                    }
                } finally { fileBusy = false }
            }
        }
    }
    LaunchedEffect(Unit) {
        val n = withContext(Dispatchers.IO) { fileLibrary.count() }
        if (!fileBusy) fileStatus = "$n files stored • local only"
    }
    var modelStatus by remember { mutableStateOf("No GGUF model loaded") }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val health = modelLoader.importAndLoad(uri)
            modelStatus = health.detail
        }
    }
    LaunchedEffect(Unit) {
        val health = modelLoader.restoreActive()
        modelStatus = health.detail
    }

    // P45 (thread P19E, §6): screen-close / rotation cancels every in-flight
    // session so a late response updates nothing (no stale state).
    // Phase A: also wire the live agent-progress callback (the bridge hops each
    // event to the main thread before invoking it) and clear it on dispose.
    DisposableEffect(Unit) {
        bridge.onAgentEvent = { event ->
            agentProgress = when (event.phase) {
                "ROUND" -> "agent • round ${event.round}"
                "TOOL_CALL" -> "agent • round ${event.round} • calling ${event.tool}"
                "TOOL_RESULT" -> "agent • round ${event.round} • ${event.tool} ${event.detail}"
                "SERVE_LOCAL" -> "agent • cloud down • answering on-device"
                else -> "agent • ${event.phase}"
            }
        }
        onDispose {
            bridge.onAgentEvent = null
            bridge.cancelAll()
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("LOLA", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (mseepeeMode) "MSEEPE" else if (agentMode) "AGENT" else mode.name, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { showSettings = true }) { Text("Provider") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { modelPicker.launch(arrayOf("application/octet-stream", "application/*")) }) {
                Text("Select GGUF")
            }
            Text(modelStatus, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = !folderBusy && !fileBusy && state !is ChatBridgeState.Loading, onClick = { folderPicker.launch(null) }) { Text("Import Work folder") }
            Spacer(Modifier.width(8.dp))
            Text(workStatus, style = MaterialTheme.typography.bodySmall)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = !fileBusy && !folderBusy && state !is ChatBridgeState.Loading,
                onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Import files") }
            TextButton(enabled = !fileBusy && !folderBusy && state !is ChatBridgeState.Loading,
                onClick = { confirmClear = true }) { Text("Clear") }
            com.msa.lola.hermes.HermesPanel(enabled = !fileBusy && !folderBusy && state !is ChatBridgeState.Loading)
        }
        com.msa.lola.database.DatabasePanel(bridge, enabled = !fileBusy && !folderBusy && sendJob == null && state !is ChatBridgeState.Loading)
        Text(fileStatus, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(enabled = !folderBusy && !fileBusy && sendJob == null && state !is ChatBridgeState.Loading,
                    onClick = { specialistMenu = true }) { Text("Local specialists") }
                DropdownMenu(expanded = specialistMenu, onDismissRequest = { specialistMenu = false }) {
                    LolaSpecialist.entries.forEach { role ->
                        DropdownMenuItem(text = { Text(role.title) }, onClick = {
                            specialistMenu = false
                            prompt = role.command
                        })
                    }
                }
            }
            Text("Advisory roles • no cloud", style = MaterialTheme.typography.labelSmall)
        }
        Text("/find-files • /ask-files • /search-work (local only)", style = MaterialTheme.typography.labelSmall)
        if (confirmClear) AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear private file copies?") },
            text = { Text("Original documents will not be deleted.") },
            confirmButton = { TextButton(onClick = {
                confirmClear = false; fileBusy = true
                scope.launch {
                    try { fileStatus = withContext(Dispatchers.IO) { "Removed ${fileLibrary.clear()} private copies" } }
                    catch (e: Exception) { fileStatus = "Clear failed: ${e.message}" }
                    finally { fileBusy = false }
                }
            }) { Text("Clear copies") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )

        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (val current = state) {
                ChatBridgeState.Idle -> Text("Ask LOLA anything.")
                ChatBridgeState.Loading -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Phase A: show live round/tool activity for an agent run
                    // instead of a bare dead spinner.
                    if ((agentMode || mseepeeMode) && agentProgress.isNotEmpty()) {
                        Text(agentProgress, style = MaterialTheme.typography.bodySmall)
                    }
                    CircularProgressIndicator()
                }
                ChatBridgeState.Stopped -> Text("Stopped.")
                is ChatBridgeState.OfflineWorkResults -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OFFLINE WORK • on-device results", style = MaterialTheme.typography.labelMedium)
                    SelectionContainer { Text(current.text) }
                }
                is ChatBridgeState.Failed -> Card(Modifier.fillMaxWidth()) {
                    Text(current.message, Modifier.padding(16.dp))
                }
                is ChatBridgeState.Ready -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (current.local) "LOCAL • ${current.provider}" else "PROVIDER • ${current.provider}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    LolaChatScreen(current.response)
                    // Phase A: agent provenance card — how the answer was
                    // produced and which lola tools the cloud model ran.
                    val a = current.agent
                    if (a != null) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("AGENT", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "via ${a.via} • ${a.status} • ${a.rounds} round${if (a.rounds == 1) "" else "s"}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (a.tools.isNotEmpty()) {
                                    Text("Tools the model called", style = MaterialTheme.typography.labelMedium)
                                    a.tools.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                                } else {
                                    Text("No tools needed — answered directly.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Phase A: agent toggle. When on, it supersedes the routing chips
        // (the agent path is cloud-orchestrated with on-device tools).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = mseepeeMode,
                onClick = { mseepeeMode = !mseepeeMode; if (mseepeeMode) agentMode = false },
                label = { Text("MSEEPE") },
            )
            FilterChip(
                selected = agentMode,
                onClick = { agentMode = !agentMode; if (agentMode) mseepeeMode = false },
                label = { Text("Agent") },
                trailingIcon = {
                    Text(
                        if (agentMode) "ON" else "OFF",
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
            )
            Spacer(Modifier.width(4.dp))
            Text(
                if (mseepeeMode) "Coding • research • summaries (review first)" else "Cloud plans • lola tools execute",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoutingMode.entries.forEach { item ->
                FilterChip(
                    selected = !agentMode && !mseepeeMode && mode == item,
                    enabled = !agentMode && !mseepeeMode,
                    onClick = { mode = item },
                    label = { Text(item.name) },
                )
            }
        }

        val loading = state is ChatBridgeState.Loading
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.weight(1f),
                label = { Text(if (mseepeeMode) "MSEEPE task" else if (agentMode) "Message (agent)" else "Message") },
                enabled = !loading,
            )
            // P45 (thread P19E, §9 Concurrency): Stop mid-generation — the
            // transport aborts the live connection, the session is CANCELLED,
            // and a late response updates nothing. Send and Stop never overlap.
            if (loading) {
                Button(onClick = {
                    stopRequested = true
                    sendEpoch++
                    bridge.stopCurrent()
                    sendJob?.cancel()
                    state = ChatBridgeState.Stopped
                }) { Text("Stop") }
            } else {
                Button(
                    onClick = {
                        val submitted = prompt
                        stopRequested = false
                        val requestEpoch = ++sendEpoch
                        state = ChatBridgeState.Loading
                        agentProgress = if (agentMode || mseepeeMode) "agent • starting" else ""
                        sendJob = scope.launch {
                            val command = LocalChatCommand.parse(submitted)
                            val next = try {
                                if (command != null && (command.kind == LocalChatCommand.Kind.FIND_FILES || command.kind == LocalChatCommand.Kind.ASK_FILES)) {
                                val ask = command.kind == LocalChatCommand.Kind.ASK_FILES
                                val prefix = if (ask) "/ask-files" else "/find-files"
                                val question = command.argument
                                if (question.isBlank()) ChatBridgeState.OfflineWorkResults("Enter a keyword or question after $prefix.")
                                else try {
                                    val hits = withContext(Dispatchers.IO) {
                                        val jobContext = kotlin.coroutines.coroutineContext
                                        fileLibrary.search(question) { jobContext.ensureActive() }
                                    }
                                    if (stopRequested) ChatBridgeState.Stopped
                                    else if (hits.isEmpty()) ChatBridgeState.OfflineWorkResults("No matching local excerpts. Try another keyword or import files.")
                                    else if (!ask) ChatBridgeState.OfflineWorkResults(com.msa.lola.work.OfflineFileLibrary.evidence(hits))
                                    else {
                                        val evidence = com.msa.lola.work.OfflineFileLibrary.evidence(hits)
                                        val answer = bridge.submit(com.msa.lola.work.OfflineFileLibrary.prompt(question, hits), RoutingMode.LOCAL_ONLY)
                                        when (answer) {
                                            is ChatBridgeState.Ready -> if (answer.local) ChatBridgeState.OfflineWorkResults(
                                                "LOCAL AI (unverified interpretation):\n" + answer.response.answer.lead + "\n\nSOURCE EXCERPTS:\n" + evidence
                                            ) else ChatBridgeState.Failed("Non-local response rejected")
                                            else -> ChatBridgeState.OfflineWorkResults("Local AI unavailable; source excerpts:\n" + evidence)
                                        }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) { ChatBridgeState.Failed("Local file analysis failed: ${e.message}") }
                            } else if (command?.kind == LocalChatCommand.Kind.SEARCH_WORK) {
                                if (command.argument.isBlank()) ChatBridgeState.OfflineWorkResults("Enter a keyword after /search-work.")
                                else {
                                    val hits = withContext(Dispatchers.IO) { workIndex.search(command.argument) }
                                    ChatBridgeState.OfflineWorkResults(
                                        if (hits.isEmpty()) "No local indexed matches."
                                        else "OFFLINE WORK RESULTS (not sent to cloud):\n" +
                                            hits.joinToString("\n---\n").take(12000)
                                    )
                                }
                            } else if (command?.kind == LocalChatCommand.Kind.SPECIALIST) {
                                val role = command.specialist
                                if (role == null) ChatBridgeState.OfflineWorkResults("Select a role from Local specialists.")
                                else bridge.submitLocalSpecialist(role, command.argument)
                            } else if (mseepeeMode) {
                                bridge.submitMseepee(submitted)
                            } else if (agentMode) {
                                bridge.submitAgent(submitted)
                            } else {
                                bridge.submit(submitted, mode)
                            }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { ChatBridgeState.Failed("Chat request failed. Try again.") }
                            // P45: a late completion after the user pressed Stop
                            // updates nothing — Stopped wins (no stale state).
                            if (requestEpoch == sendEpoch) {
                                state = if (stopRequested) ChatBridgeState.Stopped else next
                                if (state is ChatBridgeState.Ready) prompt = ""
                            }
                        }
                        val launched = sendJob
                        scope.launch {
                            launched?.join()
                            if (sendJob === launched) sendJob = null
                        }
                    },
                    enabled = prompt.isNotBlank() && !fileBusy && !folderBusy && sendJob == null,
                ) { Text(if (agentMode || mseepeeMode) "Run" else "Send") }
            }
        }
    }
}