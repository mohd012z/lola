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
    var mode by remember { mutableStateOf(RoutingMode.AUTO) }
    // Phase A: agent mode — the cloud orchestrates with lola's real tools
    // (local_answer -> on-device engine, recall -> memory). When on, sending
    // routes to bridge.submitAgent and the routing chips below are ignored.
    var agentMode by remember { mutableStateOf(false) }
    var mseepeeMode by remember { mutableStateOf(false) }
    var selectedSpecialist by remember { mutableStateOf<LolaSpecialist?>(null) }
    var specialistMenuOpen by remember { mutableStateOf(false) }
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
                Text(if (selectedSpecialist != null) selectedSpecialist!!.title else if (mseepeeMode) "MSEEPE" else if (agentMode) "AGENT" else mode.name, style = MaterialTheme.typography.labelMedium)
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
            OutlinedButton(onClick = { folderPicker.launch(null) }) { Text("Import Work folder") }
            Spacer(Modifier.width(8.dp))
            Text(workStatus, style = MaterialTheme.typography.bodySmall)
        }

        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (val current = state) {
                ChatBridgeState.Idle -> Text("Ask LOLA anything.")
                ChatBridgeState.Loading -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Phase A: show live round/tool activity for an agent run
                    // instead of a bare dead spinner.
                    if ((agentMode || mseepeeMode || selectedSpecialist != null) && agentProgress.isNotEmpty()) {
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

        // Selection alone does not start an agent.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                OutlinedButton(onClick = { specialistMenuOpen = true },
                    enabled = state !is ChatBridgeState.Loading) {
                    Text(selectedSpecialist?.title ?: "Choose specialist (off)")
                }
                DropdownMenu(expanded = specialistMenuOpen,
                    onDismissRequest = { specialistMenuOpen = false }) {
                    DropdownMenuItem(text = { Text("Off — normal chat") }, onClick = {
                        selectedSpecialist = null
                        specialistMenuOpen = false
                    })
                    LolaSpecialist.entries.forEach { specialist ->
                        DropdownMenuItem(text = { Text(specialist.title) }, onClick = {
                            selectedSpecialist = specialist
                            agentMode = false
                            mseepeeMode = false
                            specialistMenuOpen = false
                        })
                    }
                }
            }
        }
        if (selectedSpecialist != null) {
            Text("On demand only. Run may use your configured online provider; do not include private files.",
                style = MaterialTheme.typography.bodySmall)
        }

        // Phase A: agent toggle. When on, it supersedes the routing chips
        // (the agent path is cloud-orchestrated with on-device tools).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = mseepeeMode,
                onClick = { mseepeeMode = !mseepeeMode; if (mseepeeMode) { agentMode = false; selectedSpecialist = null } },
                label = { Text("MSEEPE") },
            )
            FilterChip(
                selected = agentMode,
                onClick = { agentMode = !agentMode; if (agentMode) { mseepeeMode = false; selectedSpecialist = null } },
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
                    selected = selectedSpecialist == null && !agentMode && !mseepeeMode && mode == item,
                    enabled = selectedSpecialist == null && !agentMode && !mseepeeMode,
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
                label = { Text(if (selectedSpecialist != null) "Specialist task" else if (mseepeeMode) "MSEEPE task" else if (agentMode) "Message (agent)" else "Message") },
                enabled = !loading,
            )
            // P45 (thread P19E, §9 Concurrency): Stop mid-generation — the
            // transport aborts the live connection, the session is CANCELLED,
            // and a late response updates nothing. Send and Stop never overlap.
            if (loading) {
                Button(onClick = {
                    stopRequested = true
                    if (!bridge.stopCurrent()) state = ChatBridgeState.Stopped
                }) { Text("Stop") }
            } else {
                Button(
                    onClick = {
                        val submitted = prompt
                        stopRequested = false
                        state = ChatBridgeState.Loading
                        agentProgress = if (agentMode || mseepeeMode || selectedSpecialist != null) "agent • starting" else ""
                        scope.launch {
                            val specialistAtSubmit = selectedSpecialist
                            val next = if (specialistAtSubmit != null) {
                                bridge.submitSpecialist(specialistAtSubmit, submitted)
                            } else if (mseepeeMode) {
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
                    enabled = prompt.isNotBlank(),
                ) { Text(if (selectedSpecialist != null || agentMode || mseepeeMode) "Run" else "Send") }
            }
        }
    }
}