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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import com.msa.lola.settings.LolaSettingsHubScreen
import com.msa.lola.works.DocumentWorks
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
 *
 * Recheck #3 (2026-10-17, "recheck the ui, that is not in plan"): stripped
 * everything not asked for — the "LOLA" hero empty state (back to the plain
 * "Ask LOLA anything."), the follow-up SUGGESTION chips (he wanted the dead
 * buttons FIXED, not new suggested prompts), and per-bubble timestamps.
 * Every element that remains traces to a documented request.
 *
 * Recheck #4 (2026-10-17, "create better ui show what is needed, the rest
 * put in setting or category, rearrange all button"): the chat surface now
 * shows ONLY what answering needs — header (LOLA + New chat + Settings),
 * the conversation, the routing chips, the agent toggle, and the composer
 * (Send/Stop/attach). Font size, agent management, model management and the
 * cloud-provider screen moved into the categorized Settings hub
 * (LolaSettingsHubScreen: Chat / Agents / Models / Cloud provider). The
 * model STATUS line stays (state, not a control). The header identity is
 * preserved (plain row, no app bar — the recheck #2 rule).
 */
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
    worksCorpus: DocumentWorks.Corpus? = null,
) {
    var prompt by remember { mutableStateOf("") }
    var state: ChatBridgeState by remember { mutableStateOf(ChatBridgeState.Idle) }
    var stopRequested by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(RoutingMode.AUTO) }
    // Phase A: agent mode — the cloud orchestrates with lola's real tools
    // (local_answer -> on-device engine, recall -> memory). When on, sending
    // routes to bridge.submitAgent and the routing chips below are ignored.
    var agentMode by remember { mutableStateOf(false) }
    // Font scale for the conversation (Anam: editable font size). 0.8..1.5.
    // OBSERVABLE: the Settings hub writes it through its onTextScale callback
    // so the conversation recomposes (recheck #2's plain-var rule).
    var textScale by remember { mutableStateOf(1f) }
    // Offline model download (Anam): the Models dialog (catalog download +
    // SAF import), reached from the Settings hub (recheck #4).
    var showModels by remember { mutableStateOf(false) }
    // Attachments: picked files, read OFF-DEVICE into text (DocumentReader).
    // pendingDoc = (fileName, readableText); docStatus is ALWAYS shown when
    // non-blank (success OR failure) — the previous screen hid failures.
    var pendingDoc by remember { mutableStateOf<Pair<String, String>?>(null) }
    var docStatus by remember { mutableStateOf("") }
    // INTEGRATION: bridge.history is a plain (non-observable) var — mirror it
    // here so the conversation log actually recomposes (recheck #2).
    var turns by remember { mutableStateOf(emptyList<StoredTurn>()) }
    var modelStatus by remember { mutableStateOf("No GGUF model loaded") }
    // Multi-agent: the manager screen (create up to 10, pick professional
    // type, select for this chat). Full-screen with its own Back button,
    // reached from the Settings hub (recheck #4).
    // INTEGRATION: selectedAgent is a screen-local observable mirror of the
    // (plain, non-observable) bridge.selectedAgent — declared BEFORE the
    // early return because the manager screen reads/writes it.
    var selectedAgent by remember { mutableStateOf(bridge.selectedAgent) }
    var showAgents by remember { mutableStateOf(false) }
    // Recheck #5 (Anam: "add selection agent, on above chat box"): the
    // selector's roster — loaded from the persisted store (the same DataStore
    // the Agents manager reads/writes). Keyed on showAgents so it reloads
    // after returning from the manager (a newly created agent appears here).
    var agentRoster by remember { mutableStateOf(emptyList<AgentProfile>()) }
    LaunchedEffect(showAgents) {
        agentRoster = bridge.agentStore?.list() ?: emptyList()
    }
    // Works corpus (v2 shell): when the Works tab has imported a folder, its
    // off-device text becomes prompt context for the chat — the "answer about
    // my imported documents" capability. Null (no corpus) => unchanged behaviour.
    // The char budget is chosen at SEND time by routing mode: the LOCAL engine
    // has a 4096-token context (~9k chars), so a large corpus is truncated to
    // fit; CLOUD (512k ctx) can take much more.
    fun corpusContextFor(mode: RoutingMode): String? {
        val corpus = worksCorpus ?: return null
        if (corpus.readCount == 0) return null
        val budget = if (mode == RoutingMode.CLOUD) 120_000 else 6_000
        return DocumentWorks().promptContext(corpus, budget).takeIf { it.isNotBlank() }
    }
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
    // Settings hub (recheck #4: font / agents / models / providers move out
    // of the chat surface into categories). Declared after textScale,
    // modelStatus and showAgents — the hub renders all three.
    var showHub by remember { mutableStateOf(false) }
    var showProvidersFromHub by remember { mutableStateOf(false) }
    if (showHub) {
        LolaSettingsHubScreen(
            textScale = textScale,
            onTextScale = { textScale = it },
            modelStatus = modelStatus,
            onManageAgents = { showHub = false; showAgents = true },
            onManageModels = { showModels = true },
            onManageProviders = { showProvidersFromHub = true },
            onBack = { showHub = false },
        )
        return
    }
    // Cloud providers (ChatGPT / Minda / Groq) — reached from the hub.
    if (showProvidersFromHub) {
        LolaProviderSettingsScreen(configRepo, secrets, factory) { showProvidersFromHub = false }
        return
    }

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
        // Header (recheck #4 rearrangement): [LOLA mode] ........ [New chat] [Settings].
        // Provider moved into the Settings hub (categorized); font size too.
        // Header IDENTITY preserved (plain row, no app bar — recheck #2 rule).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LOLA", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.width(8.dp))
                Text(if (agentMode) "AGENT" else mode.name, style = MaterialTheme.typography.labelMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    scope.launch {
                        bridge.newChat()
                        turns = emptyList()
                    }
                }) { Text("New chat") }
                TextButton(onClick = { showHub = true }) { Text("Settings") }
            }
        }

        // Model status — STATE, not a control (recheck #4): management moved
        // to Settings → Models; the line just tells what is loaded.
        Text(
            modelStatus,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // The conversation: Q&A pairs, agent provenance, honest errors.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ConversationView(
                history = turns,
                loading = state is ChatBridgeState.Loading,
                loadingLine = if (agentMode) agentProgress else "",
                textScale = textScale,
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

        // Recheck #5 (Anam: "add selection agent, on above chat box"): the
        // agent SELECTOR — pill chips (the LOLA Aigentic UI's #agentRow style)
        // directly above the composer. "no agent" = plain prompt
        // (byte-identical to never selecting one). Selecting here is the same
        // action the Agents manager's "tap a row" performs.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Local snapshot: `selectedAgent` is a delegated property, so it
            // can't smart-cast after a null check — read it once.
            val sel = selectedAgent
            Text(
                "agent:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp),
            )
            Text(
                if (sel == null) "no agent (plain prompt)"
                else "selected: ${sel.name}",
                style = MaterialTheme.typography.labelSmall,
                color = if (sel == null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 4.dp),
            )
            Spacer(Modifier.width(4.dp))
            AgentPill(
                label = "none",
                selected = sel == null,
                onClick = {
                    bridge.selectedAgent = null
                    selectedAgent = null
                },
            )
            agentRoster.forEach { a ->
                AgentPill(
                    label = "${a.name} · ${a.capability.label}",
                    selected = sel != null && sel.id == a.id,
                    onClick = {
                        bridge.selectedAgent = a
                        selectedAgent = a
                    },
                )
            }
        }

        val loading = state is ChatBridgeState.Loading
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
                            // Works corpus context (v2 shell): when a folder has
                            // been imported, the off-device document text is
                            // prefixed to the prompt sent to the model (NOT to
                            // the displayed user bubble) so a Works question
                            // answers about the imported documents. No corpus =>
                            // the exact pre-change prompt. The char budget is
                            // mode-aware (corpusContextFor): local's 4096-token
                            // context can't carry a 120k-char corpus.
                            val submitted = corpusContextFor(mode)?.let {
                                "Refer to these documents if relevant:\n$it\n\n$submitted"
                            } ?: submitted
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

/**
 * Recheck #5: the agent-selector pill (the LOLA Aigentic UI's `.chip` —
 * a rounded pill, border-only, accent when selected). One per roster agent
 * in the row above the composer.
 */
@Composable
private fun AgentPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
            )
            .border(
                width = 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
