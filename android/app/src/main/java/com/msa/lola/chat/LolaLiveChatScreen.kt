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
    val workIndex = remember { OfflineWorkIndex(context.contentResolver, java.io.File(context.filesDir, "mseepee-work")) }
    var workStatus by remember { mutableStateOf("No offline folder indexed") }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            workStatus = "Indexing offline folder…"
            workStatus = try {
                val result = withContext(Dispatchers.IO) { workIndex.importTree(uri) }
                "Indexed ${result.indexed} text/code files; skipped ${result.skipped}"
            } catch (e: Exception) { "Index failed: ${e.message ?: "unknown"}" }
        }
    }
    var modelStatus by remember { mutableStateOf("No GGUF model loaded") }
    var modelBusy by remember { mutableStateOf(true) }
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            modelBusy = true
            modelStatus = "Loading GGUF…"
            try {
                modelStatus = modelLoader.importAndLoad(uri).detail
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                modelStatus = "Model load failed: ${e.message ?: "unknown"}"
            } finally { modelBusy = false }
        }
    }
    LaunchedEffect(Unit) {
        try {
            modelStatus = modelLoader.restoreActive().detail
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            modelStatus = "Model restore failed: ${e.message ?: "unknown"}"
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
                    Text("Model: $modelStatus")
                    Text("Workspace: $workStatus")
                    Text("Local only prevents cloud fallback. Agent, MSEEPEE, Auto and Hybrid may use configured providers.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showStatus = false }) { Text("Close") } },
        )
    }
    Column(
        Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("MSA.LOLA", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box {
                TextButton(onClick = { modeMenu = true }, enabled = !loading && !modelBusy,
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
            TextButton(onClick = { showSettings = true }, enabled = !loading && !modelBusy,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Settings") }
        }
        TextButton(onClick = { showStatus = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(modelStatus, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Details")
        }
        HorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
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

        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom) {
            Box {
                OutlinedButton(onClick = { attachMenu = true }, enabled = !loading && !modelBusy,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    contentPadding = PaddingValues(0.dp)) { Text("+", style = MaterialTheme.typography.titleLarge) }
                DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    DropdownMenuItem(text = { Text("Import Work folder") }, onClick = {
                        attachMenu = false; folderPicker.launch(null)
                    })
                    DropdownMenuItem(text = { Text("Select GGUF model") }, onClick = {
                        attachMenu = false; modelPicker.launch(arrayOf("application/octet-stream", "application/*"))
                    })
                    DropdownMenuItem(text = { Text("Workspace & model details") }, onClick = {
                        attachMenu = false; showStatus = true
                    })
                }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.weight(1f),
                label = { Text(if (mseepeeMode) "MSEEPE task" else if (agentMode) "Message (agent)" else "Message") },
                enabled = !loading,
                minLines = 1,
                maxLines = 4,
            )
            // P45 (thread P19E, §9 Concurrency): Stop mid-generation — the
            // transport aborts the live connection, the session is CANCELLED,
            // and a late response updates nothing. Send and Stop never overlap.
            if (loading) {
                Button(onClick = {
                    stopRequested = true
                    if (!bridge.stopCurrent()) state = ChatBridgeState.Stopped
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Stop") }
            } else {
                Button(
                    onClick = {
                        val submitted = prompt
                        stopRequested = false
                        state = ChatBridgeState.Loading
                        agentProgress = if (agentMode || mseepeeMode) "agent • starting" else ""
                        scope.launch {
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
                            // P45: a late completion after the user pressed Stop
                            // updates nothing — Stopped wins (no stale state).
                            state = if (stopRequested) ChatBridgeState.Stopped else next
                            if (state is ChatBridgeState.Ready) prompt = ""
                        }
                    },
                    enabled = prompt.isNotBlank() && !modelBusy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (agentMode || mseepeeMode) "Run" else "Send") }
            }
        }
    }
}