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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import android.content.Intent
import android.net.Uri
import com.msa.lola.work.OfflineWorkIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.security.SecretStore
import com.msa.lola.settings.LolaProviderSettingsScreen
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.saveable.rememberSaveable
import com.msa.lola.engine.RoutingMode
import kotlinx.coroutines.launch

@Composable
fun LolaLiveChatScreen(
    bridge: LolaChatBridge,
    modelLoader: AndroidModelLoader,
    configRepo: ProviderConfigRepository,
    secrets: SecretStore,
    factory: ProviderFactory,
    knowledgeDb: com.msa.lola.knowledge.EntityKnowledgeDatabase? = null,
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var attachMenu by remember { mutableStateOf(false) }
    var showStatus by remember { mutableStateOf(false) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var state: ChatBridgeState by remember { mutableStateOf(ChatBridgeState.Idle) }
    var stopRequested by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(RoutingMode.AUTO) }
    // Phase A: agent mode — the cloud orchestrates with lola's real tools
    // (local_answer -> on-device engine, recall -> memory). When on, sending
    // routes to bridge.submitAgent and the routing chips below are ignored.
    var agentMode by rememberSaveable { mutableStateOf(false) }
    var mseepeeMode by rememberSaveable { mutableStateOf(false) }
    // Phase A: live agent progress line ("agent • round 2 • calling local_answer").
    var agentProgress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var lastSubmitted by rememberSaveable { mutableStateOf("") }
    var sendNotice by remember { mutableStateOf("") }
    val starterUrl = "https://huggingface.co/tensorblock/SmolLM2-135M-Instruct-GGUF/resolve/main/SmolLM2-135M-Instruct-Q2_K.gguf?download=true"
    val workIndex = remember { OfflineWorkIndex(context.contentResolver, java.io.File(context.filesDir, "mseepee-work")) }
    var workStatus by remember { mutableStateOf("No offline folder indexed") }
    var knowledgeStatus by remember { mutableStateOf("Checking knowledge…") }
    var knowledgeBusy by remember { mutableStateOf(false) }
    LaunchedEffect(knowledgeDb) {
        knowledgeStatus = try {
            val count = withContext(Dispatchers.IO) { knowledgeDb?.count() ?: 0L }
            "$count local question aliases"
        } catch (e: Exception) { "Knowledge database unavailable: ${e.message ?: "unknown"}" }
    }
    val knowledgePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && knowledgeDb != null && !knowledgeBusy) {
            knowledgeBusy = true
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openInputStream(uri) ?: error("Cannot open knowledge pack")
                        val added = knowledgeDb.importPack(stream)
                        "Imported $added aliases · ${knowledgeDb.count()} total"
                    }
                    knowledgeStatus = result
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { knowledgeStatus = "Knowledge import failed: ${e.message ?: "unknown"}" }
                finally { knowledgeBusy = false }
            }
        }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            workStatus = "Indexing offline folder…"
            workStatus = try {
                val result = withContext(Dispatchers.IO) { workIndex.importTree(uri) }
                "Indexed ${result.indexed} text/code files; skipped ${result.skipped}"
            } catch (e: Exception) { "Index failed: ${e.message ?: "unknown"}" }
        }
    }
    val modelStatus by modelLoader.status.collectAsState()
    var modelError by remember { mutableStateOf("") }
    var modelBusy by remember { mutableStateOf(true) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !modelBusy) {
            modelBusy = true
            modelError = ""
            sendNotice = ""
            scope.launch {
                try {
                    modelLoader.importAndLoad(uri)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    modelError = "Model load failed: ${e.message ?: "unknown"}"
                } finally { modelBusy = false }
            }
        }
    }
    LaunchedEffect(Unit) {
        try {
            modelLoader.restoreActive()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            modelError = "Model restore failed: ${e.message ?: "unknown"}"
        } finally { modelBusy = false }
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

    val loading = state is ChatBridgeState.Loading
    var livePreview by remember { mutableStateOf(com.msa.lola.engine.LocalGenerationPreview()) }
    var elapsedSeconds by remember { mutableStateOf(0L) }
    LaunchedEffect(loading) {
        if (!loading) return@LaunchedEffect
        livePreview = com.msa.lola.engine.LocalGenerationPreview()
        elapsedSeconds = 0L
        val started = android.os.SystemClock.elapsedRealtime()
        while (true) {
            // Stop can arrive before the IO dispatcher publishes its session token.
            if (stopRequested) bridge.stopCurrent()
            val nextPreview = bridge.localPreview()
            if (nextPreview.stage > 0) livePreview = nextPreview
            elapsedSeconds = (android.os.SystemClock.elapsedRealtime() - started) / 1000
            kotlinx.coroutines.delay(150)
        }
    }
    val statusText = modelError.ifBlank { modelStatus }
    fun send() {
        if (state is ChatBridgeState.Loading || prompt.isBlank()) return
        if (modelBusy) {
            sendNotice = "Model operation in progress: $statusText"
            return
        }
        val submitted = prompt.trim()
        lastSubmitted = submitted
        sendNotice = ""
        focus.clearFocus(force = true)
        stopRequested = false
        state = ChatBridgeState.Loading
        agentProgress = if (agentMode || mseepeeMode) "agent • starting" else ""
        scope.launch {
            try {
                if (stopRequested) {
                    state = ChatBridgeState.Stopped
                    return@launch
                }
                val next = if (mseepeeMode) {
                    if (submitted.startsWith("/search-work ")) {
                        val hits = withContext(Dispatchers.IO) {
                            workIndex.search(submitted.removePrefix("/search-work "))
                        }
                        ChatBridgeState.OfflineWorkResults(
                            if (hits.isEmpty()) "No local indexed matches."
                            else "OFFLINE WORK RESULTS (not sent to cloud):\n" +
                                hits.joinToString("\n---\n").take(12000)
                        )
                    } else bridge.submitMseepee(submitted)
                } else if (agentMode) {
                    bridge.submitAgent(submitted)
                } else {
                    bridge.submit(submitted, mode)
                }
                state = if (stopRequested) ChatBridgeState.Stopped else next
                if (state is ChatBridgeState.Ready || state is ChatBridgeState.OfflineWorkResults) prompt = ""
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state = if (stopRequested) ChatBridgeState.Stopped
                    else ChatBridgeState.Failed(e.message ?: "Request failed. Check model or provider settings.")
            }
        }
    }
    val selectedMode = when {
        mseepeeMode -> "MSEEPEE"
        agentMode -> "Agent"
        mode == RoutingMode.LOCAL_ONLY -> "Local only"
        mode == RoutingMode.HYBRID -> "Hybrid"
        else -> "Auto"
    }
    if (showSettings) {
        LolaProviderSettingsScreen(configRepo, secrets, factory) { showSettings = false }
        return
    }
    if (showStatus) {
        AlertDialog(
            onDismissRequest = { showStatus = false },
            title = { Text("Runtime & workspace") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Mode: $selectedMode")
                    Text("GGUF: $statusText")
                    Text("Workspace: $workStatus")
                    Text("Knowledge: $knowledgeStatus")
                    Text("Local only prevents cloud fallback. Agent, MSEEPEE, Auto and Hybrid may use configured providers.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showStatus = false }) { Text("Close") } },
        )
    }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("MSA.LOLA", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box {
                TextButton(onClick = { modeMenu = true }, enabled = !loading,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("$selectedMode ▾") }
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    RoutingMode.entries.forEach { item ->
                        val label = when (item) {
                            RoutingMode.LOCAL_ONLY -> "Local only · no cloud"
                            RoutingMode.AUTO -> "Auto · cloud capable"
                            RoutingMode.HYBRID -> "Hybrid · cloud capable"
                        }
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            mode = item; agentMode = false; mseepeeMode = false; modeMenu = false
                        })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Agent · cloud capable") }, onClick = {
                        agentMode = true; mseepeeMode = false; modeMenu = false
                    })
                    DropdownMenuItem(text = { Text("MSEEPEE · engineering") }, onClick = {
                        mseepeeMode = true; agentMode = false; modeMenu = false
                    })
                }
            }
            TextButton(onClick = { showSettings = true }, enabled = !loading,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Settings") }
        }
        TextButton(onClick = { showStatus = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(statusText, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Details")
        }
        HorizontalDivider()

        Column(Modifier.weight(1f, fill = true).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (lastSubmitted.isNotBlank()) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.align(Alignment.End)) {
                    SelectionContainer { Text(lastSubmitted, Modifier.padding(12.dp)) }
                }
            }
            when (val current = state) {
                ChatBridgeState.Idle -> Column(Modifier.fillMaxWidth().padding(top = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("How can I help?", style = MaterialTheme.typography.headlineSmall)
                    Text("Ask a question, analyze code, or import a local work folder using +.",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("For private work, select Local only before sending.",
                        style = MaterialTheme.typography.bodySmall)
                }
                ChatBridgeState.Loading -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Phase A: show live round/tool activity for an agent run
                    // instead of a bare dead spinner.
                    if ((agentMode || mseepeeMode) && agentProgress.isNotEmpty()) {
                        Text(agentProgress, style = MaterialTheme.typography.bodySmall)
                    }
                    if (livePreview.stage > 0) {
                        val phase = when (livePreview.stage) {
                            1 -> "Preparing local model"
                            2 -> "Reading prompt"
                            else -> "Generating • ${livePreview.tokens} tokens"
                        }
                        Text(if (stopRequested) "Stopping local inference…" else "$phase · ${elapsedSeconds}s",
                            style = MaterialTheme.typography.labelMedium)
                        if (livePreview.text.isNotBlank()) SelectionContainer {
                            Text(livePreview.text, style = MaterialTheme.typography.bodyLarge)
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        Text(if (stopRequested) "Stopping…" else "Working · ${elapsedSeconds}s",
                            style = MaterialTheme.typography.labelMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                ChatBridgeState.Stopped -> Column {
                    Text("Stopped.")
                    if (livePreview.text.isNotBlank()) SelectionContainer { Text(livePreview.text) }
                }
                is ChatBridgeState.OfflineWorkResults -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OFFLINE WORK • on-device results", style = MaterialTheme.typography.labelMedium)
                    SelectionContainer { Text(current.text) }
                }
                is ChatBridgeState.Failed -> Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(current.message)
                        Text("Check GGUF status or configure a provider in Settings.", style = MaterialTheme.typography.bodySmall)
                    }
                }
                is ChatBridgeState.Ready -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (current.local) "LOCAL • ${current.provider}" else "PROVIDER • ${current.provider}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    LolaChatScreen(current.response, embedded = true)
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

        HorizontalDivider()
        if (sendNotice.isNotBlank()) Text(sendNotice, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom) {
            Box {
                OutlinedButton(onClick = { attachMenu = true }, enabled = !loading,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    contentPadding = PaddingValues(0.dp)) { Text("+", style = MaterialTheme.typography.titleLarge) }
                DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    DropdownMenuItem(text = { Text("Import Work folder") }, onClick = {
                        attachMenu = false; folderPicker.launch(null)
                    })
                    DropdownMenuItem(text = { Text("Import GGUF model") }, enabled = !modelBusy, onClick = {
                        attachMenu = false; modelPicker.launch(arrayOf("application/octet-stream", "application/*"))
                    })
                    DropdownMenuItem(text = { Text("Download small GGUF · 88 MB") }, onClick = {
                        attachMenu = false
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(starterUrl)))
                            sendNotice = "Download in browser, then + → Import GGUF model from Downloads."
                        } catch (e: Exception) {
                            sendNotice = "Cannot open download link. Use an Android browser."
                        }
                    })
                    DropdownMenuItem(text = { Text("Import knowledge pack (TSV)") }, enabled = knowledgeDb != null && !knowledgeBusy, onClick = {
                        attachMenu = false
                        knowledgePicker.launch(arrayOf("text/*", "application/octet-stream"))
                    })
                    DropdownMenuItem(text = { Text("Workspace & model details") }, onClick = {
                        attachMenu = false; showStatus = true
                    })
                }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it; sendNotice = "" },
                modifier = Modifier.weight(1f),
                label = { Text(if (mseepeeMode) "MSEEPE task" else if (agentMode) "Message (agent)" else "Message") },
                enabled = !loading,
                minLines = 1,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )
            // P45 (thread P19E, §9 Concurrency): Stop mid-generation — the
            // transport aborts the live connection, the session is CANCELLED,
            // and a late response updates nothing. Send and Stop never overlap.
            if (loading) {
                Button(onClick = {
                    stopRequested = true
                    bridge.stopCurrent() // Keep admission closed until the current coroutine returns.
                }, enabled = !stopRequested, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (stopRequested) "Stopping…" else "Stop") }
            } else {
                Button(
                    onClick = { send() },
                    enabled = prompt.isNotBlank(),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (agentMode || mseepeeMode) "Run" else "Send") }
            }
        }
    }
}