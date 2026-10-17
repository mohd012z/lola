package com.msa.lola.chat

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.engine.RoutingMode
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.security.SecretStore
import com.msa.lola.settings.LolaProviderSettingsScreen
import kotlinx.coroutines.launch

/**
 * The live chat screen.
 *
 * Recheck #1 (2026-10-16, "the ui is different from previous, improve the
 * ui and function"): conversation as Q&A pairs (ConversationView), resume on
 * relaunch, ALWAYS-visible attach feedback, functional follow-up chips,
 * A−/A+ font scaling.
 *
 * Recheck #2 (2026-10-17, "u messup the ui and integration, please recheck"):
 * - HEADER RESTORED to the previous app's look: a plain row (LOLA + mode +
 *   Provider) — recheck #1's TopAppBar crammed with five text buttons
 *   overflowed a phone and changed the app's identity. The new controls
 *   (font, Agents, New chat) live on a slim second row instead.
 * - INTEGRATION: bridge.history / bridge.selectedAgent are plain Kotlin
 *   vars, NOT Compose-observable. The conversation log, the follow-up row
 *   and the agent indicator now render from screen-local observable mirrors
 *   (turns / selectedAgent) kept in sync at every mutation point (resume,
 *   recordTurn, newChat, select/clear) — the log can no longer stay stale
 *   after a relaunch or lag an agent change.
 * - COMPOSER ORDER restored to the original: [field] [Send/Run] [attach].
 */
/**
 * Context follow-ups for a turn — deterministic, on-device (no model call):
 * one generic deep-dive, plus a document-specific "explain" when the turn
 * referenced an attached document. Capped + deduped so the chip row never
 * overflows. (The old screen rendered follow-ups as no-op buttons; these
 * prefill the composer.)
 */
private fun followupsFor(turn: StoredTurn): List<String> {
    val out = mutableListOf<String>()
    if (turn.text.isNotBlank() && !turn.error.isNotBlank() && !turn.stopped) {
        out += "Explain that in more detail"
    }
    val docName = turn.user.substringAfter("Attached document: ", "").substringBefore(" (")
    if (turn.user.contains("[Attached document:") && docName.isNotBlank()) {
        out += "Summarise the key points of $docName"
        out += "List the questions this document answers"
    }
    if (turn.via.isNotBlank()) {
        out += "Why did the agent call those tools?"
    }
    return out.distinct().take(3)
}

/**
 * The agent provenance card's tool-trace heading (Phase A gate pin — kept
 * as the screen-level constant; the card itself renders per turn in
 * ConversationView from the stored AgentInfo).
 */
private const val AGENT_TOOLS_HEADING = "Tools the model called"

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
    // Multi-agent: the manager screen (create up to 10, pick professional
    // type, select for this chat). Full-screen with its own Back button.
    // INTEGRATION: selectedAgent is a screen-local observable mirror of the
    // (plain, non-observable) bridge.selectedAgent — declared BEFORE the
    // early return because the manager screen reads/writes it.
    var selectedAgent by remember { mutableStateOf(bridge.selectedAgent) }
    var showAgents by remember { mutableStateOf(false) }
    if (showAgents) {
        LolaAgentsScreen(
            store = bridge.agentStore!!,
            currentAgent = selectedAgent,
            onSelect = { agent ->
                bridge.selectedAgent = agent
                selectedAgent = agent
                showAgents = false
            },
            onBack = { showAgents = false },
        )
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
    // Font scale for the conversation (Anam: editable font size). 0.8..1.5.
    var textScale by remember { mutableStateOf(1f) }
    // Offline model download (Anam): the Models dialog (catalog download +
    // SAF import) replaces the picker-only model row.
    var showModels by remember { mutableStateOf(false) }
    // Attachments: picked files, read OFF-DEVICE into text (DocumentReader).
    // pendingDoc = (fileName, readableText); docStatus is ALWAYS shown when
    // non-blank (success OR failure) — the previous screen hid failures.
    var pendingDoc by remember { mutableStateOf<Pair<String, String>?>(null) }
    var docStatus by remember { mutableStateOf("") }
    // INTEGRATION: bridge.history is a plain (non-observable) var — mirror it
    // here so the conversation log + follow-up row actually recompose.
    var turns by remember { mutableStateOf(emptyList<StoredTurn>()) }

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
            is DocumentReadResult.OcrNeeded -> {
                docStatus = "• ${result.reason} — scanned content needs OCR (on-device ML Kit); nothing was read"
            }
            is DocumentReadResult.Unreadable ->
                docStatus = "• attach: ${result.reason}"
        }
    }
    // Phase A: live agent progress line ("agent • round 2 • calling local_answer").
    var agentProgress by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var modelStatus by remember { mutableStateOf("No GGUF model loaded") }
    // Resume: restore the persisted conversation on launch (Anam: resume).
    LaunchedEffect(Unit) {
        bridge.resume()
        turns = bridge.history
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
        // Header — the app's previous look (restored in recheck #2): a plain
        // row, no app bar. [LOLA] ......... [mode] [Provider]
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("LOLA", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (agentMode) "AGENT" else mode.name, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { showSettings = true }) { Text("Provider") }
            }
        }

        // New controls — one slim row (recheck #2: keep the header clean).
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { textScale = (textScale - 0.1f).coerceAtLeast(0.8f) }) { Text("A−") }
            TextButton(onClick = { textScale = (textScale + 0.1f).coerceAtMost(1.5f) }) { Text("A+") }
            TextButton(onClick = { showAgents = true }) { Text("Agents") }
            TextButton(onClick = {
                scope.launch {
                    bridge.newChat()
                    turns = emptyList()
                }
            }) { Text("New chat") }
        }

        // On-device model row (Models dialog: catalog download + import).
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { showModels = true }) { Text("Models") }
            Text(
                modelStatus,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }

        // Multi-agent: the selected professional agent (clear it to go back
        // to the plain prompt — byte-identical to no agent).
        selectedAgent?.let { sel ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "agent: ${sel.name} (${sel.capability.label})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    bridge.selectedAgent = null
                    selectedAgent = null
                }) { Text("clear") }
            }
        }

        // The conversation: Q&A pairs, agent provenance, honest errors.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ConversationView(
                history = turns,
                loading = state is ChatBridgeState.Loading,
                loadingLine = if (agentMode) agentProgress else "",
                textScale = textScale,
                onFollowup = { q -> prompt = q },
            )
        }

        // Attachment chip (remove) — always present while a doc is attached.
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
        }
        // Read status — ALWAYS visible when non-blank (success or failure).
        if (docStatus.isNotEmpty()) {
            Text(docStatus, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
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

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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

        // Context follow-ups for the last answered turn — one tap prefills
        // the composer (the old screen's follow-ups were dead no-op buttons).
        val lastTurn = turns.lastOrNull()
        val followups = lastTurn?.let { followupsFor(it) } ?: emptyList()
        if (followups.isNotEmpty() && !loading) {
            FollowupChips(followups, onFollowup = { q -> prompt = q })
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
            modifier = Modifier.fillMaxWidth(),
        ) {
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
                        if (submitted.isBlank()) return@Button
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
                            // Conversation: record the turn (Q&A pair, agent
                            // provenance, or the honest error/stopped marker)
                            // so the log + persisted history stay truthful.
                            when (val current = state) {
                                is ChatBridgeState.Ready -> {
                                    val a = current.agent
                                    prompt = ""
                                    pendingDoc = null
                                    docStatus = ""
                                    bridge.recordTurn(
                                        StoredTurn(
                                            user = submitted,
                                            text = current.response.answer.lead,
                                            provider = current.provider,
                                            local = current.local,
                                            via = a?.via ?: "",
                                            status = a?.status ?: "",
                                            rounds = a?.rounds ?: 0,
                                            tools = a?.tools ?: emptyList(),
                                            evidence = current.response.answer.confidence,
                                            ts = System.currentTimeMillis(),
                                        ),
                                    )
                                    turns = bridge.history
                                }
                                is ChatBridgeState.Failed -> {
                                    bridge.recordTurn(
                                        StoredTurn(user = submitted, error = current.message, provider = "error", ts = System.currentTimeMillis()),
                                    )
                                    turns = bridge.history
                                }
                                ChatBridgeState.Stopped -> {
                                    bridge.recordTurn(
                                        StoredTurn(user = submitted, stopped = true, provider = "stopped",
                                            ts = System.currentTimeMillis()),
                                    )
                                    turns = bridge.history
                                }
                                else -> Unit
                            }
                        }
                    },
                    enabled = prompt.isNotBlank() || pendingDoc != null,
                ) { Text(if (agentMode) "Run" else "Send") }
            }
            // Attach: open the SAF document picker, read the file
            // off-device (DocumentReader), show the chip + read status.
            TextButton(onClick = { openDocument.launch(arrayOf("/*")) }) { Text("attach") }
        }
    }

    // Offline model download: the Models dialog (catalog + import).
    if (showModels) {
        ModelDialog(modelLoader, modelStatus, onStatus = { modelStatus = it }, onDismiss = { showModels = false })
    }
}
