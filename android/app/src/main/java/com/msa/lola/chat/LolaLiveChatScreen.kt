package com.msa.lola.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
    // Attachments: picked files, read OFF-DEVICE into text (DocumentReader).
    // pendingDoc = (fileName, readableText); the read state is shown as the
    // chip + status. This is the offline document path (import -> read
    // on-device -> feed to the model) with no network.
    var pendingDoc by remember { mutableStateOf<Pair<String, String>?>(null) }
    var docStatus by remember { mutableStateOf("") }

    val context = LocalContext.current
    val openDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val file = try {
            uri.toLocalFile(context)
        } catch (e: Exception) {
            docStatus = "• attach: could not read file (${e.javaClass.simpleName})"
            return@rememberLauncherForActivityResult
        }
        val reader = OfflineDocumentReader(AndroidPdfDocumentText(), AndroidMlKitDocumentOcr(), AndroidPdfPageRenderer())
        val result = reader.read(file)
        when (result) {
            is DocumentReadResult.Text -> {
                pendingDoc = file.name to result.text
                docStatus = "• attached ${file.name} — ${result.totalChars} chars (offline read)"
            }
            is DocumentReadResult.OcrNeeded ->
                docStatus = "• ${result.reason} — scanned content needs OCR (on-device ML Kit); nothing was read"
            is DocumentReadResult.Unreadable ->
                docStatus = "• attach: ${result.reason}"
        }
    }
    // Phase A: live agent progress line ("agent • round 2 • calling local_answer").
    var agentProgress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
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
                Text(if (agentMode) "AGENT" else mode.name, style = MaterialTheme.typography.labelMedium)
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

        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (val current = state) {
                ChatBridgeState.Idle -> Text("Ask LOLA anything.")
                ChatBridgeState.Loading -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Phase A: show live round/tool activity for an agent run
                    // instead of a bare dead spinner.
                    if (agentMode && agentProgress.isNotEmpty()) {
                        Text(agentProgress, style = MaterialTheme.typography.bodySmall)
                    }
                    CircularProgressIndicator()
                }
                ChatBridgeState.Stopped -> Text("Stopped.")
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

        // Attachment chip + status: the picked file, its OFF-DEVICE read
        // result (char count / ocr-needed / unreadable), and remove. The chip
        // lives in the input row next to Send — attach, then send.
        pendingDoc?.let { (name, _) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "file: $name",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                TextButton(onClick = { pendingDoc = null; docStatus = "" }) { Text("remove") }
            }
            if (docStatus.isNotEmpty()) {
                Text(docStatus, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Phase A: agent toggle. When on, it supersedes the routing chips
        // (the agent path is cloud-orchestrated with on-device tools).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = agentMode,
                onClick = { agentMode = !agentMode },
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
                "Cloud plans • lola tools execute",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoutingMode.entries.forEach { item ->
                FilterChip(
                    selected = !agentMode && mode == item,
                    enabled = !agentMode,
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
                label = { Text(if (agentMode) "Message (agent)" else "Message") },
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
                        // Attachment: read OFF-DEVICE into text and attach it
                        // to the prompt (truncated to the context budget) so
                        // the model answers about the document — LOCAL_ONLY.
                        val base = prompt.trim()
                        val (docName, docText) = pendingDoc ?: (null to null)
                        val submitted = when {
                            docText == null -> base
                            base.isBlank() -> "Summarise this attached document: $docName"
                            else -> attachDocumentToPrompt(base, docName!!, docText)
                        }
                        stopRequested = false
                        state = ChatBridgeState.Loading
                        agentProgress = if (agentMode) "agent • starting" else ""
                        scope.launch {
                            val next = if (agentMode) {
                                bridge.submitAgent(submitted)
                            } else {
                                bridge.submit(submitted, mode)
                            }
                            // P45: a late completion after the user pressed Stop
                            // updates nothing — Stopped wins (no stale state).
                            state = if (stopRequested) ChatBridgeState.Stopped else next
                            if (state is ChatBridgeState.Ready) {
                                prompt = ""
                                pendingDoc = null
                                docStatus = ""
                            }
                        }
                    },
                    enabled = prompt.isNotBlank() || pendingDoc != null,
                ) { Text(if (agentMode) "Run" else "Send") }
                // Attach: open the SAF document picker, read the file
                // off-device (DocumentReader), show the chip + read status.
                TextButton(onClick = { openDocument.launch(arrayOf("/*")) }) { Text("attach") }
            }
        }
    }
}