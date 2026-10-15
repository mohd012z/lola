package com.msa.lola.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.security.SecretStore
import com.msa.lola.settings.LolaProviderSettingsScreen
import androidx.compose.ui.unit.dp
import com.msa.lola.engine.RoutingMode
import com.msa.lola.coding.OfflineCodingWorkspace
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
    var showCode by remember { mutableStateOf(false) }
    var codePromptPending by remember { mutableStateOf(false) }
    var state: ChatBridgeState by remember { mutableStateOf(ChatBridgeState.Idle) }
    var stopRequested by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(RoutingMode.AUTO) }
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
    DisposableEffect(Unit) { onDispose { bridge.cancelAll() } }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("LOLA", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mode.name, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    showCode = !showCode
                    if (showCode) mode = RoutingMode.LOCAL_ONLY
                }) { Text(if (showCode) "Chat" else "Code") }
                TextButton(onClick = { showSettings = true }) { Text("Provider") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { modelPicker.launch(arrayOf("application/octet-stream", "application/*")) }) {
                Text("Select GGUF")
            }
            Text(modelStatus, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }

        if (showCode) OfflineCodingWorkspace(onAskAi = {
            prompt = it
            codePromptPending = true
            mode = RoutingMode.LOCAL_ONLY
        })
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (val current = state) {
                ChatBridgeState.Idle -> Text("Ask LOLA anything.")
                ChatBridgeState.Loading -> CircularProgressIndicator()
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
                }
            }
        }

        if (showCode || codePromptPending) Text("Coding privacy: LOCAL_ONLY required. External AI cannot receive this code prompt.", style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoutingMode.entries.forEach { item ->
                FilterChip(
                    selected = mode == item,
                    onClick = { if (!showCode && !codePromptPending || item == RoutingMode.LOCAL_ONLY) mode = item },
                    enabled = (!showCode && !codePromptPending) || item == RoutingMode.LOCAL_ONLY,
                    label = { Text(item.name) },
                )
            }
        }

        val loading = state is ChatBridgeState.Loading
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = prompt,
                onValueChange = {
                    prompt = it
                    if (codePromptPending && it.isEmpty()) codePromptPending = false
                },
                modifier = Modifier.weight(1f),
                label = { Text("Message") },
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
                        scope.launch {
                            val next = bridge.submit(submitted, if (showCode || codePromptPending) RoutingMode.LOCAL_ONLY else mode)
                            // P45: a late completion after the user pressed Stop
                            // updates nothing — Stopped wins (no stale state).
                            state = if (stopRequested) ChatBridgeState.Stopped else next
                            if (state is ChatBridgeState.Ready) {
                                prompt = ""
                                codePromptPending = false
                            }
                        }
                    },
                    enabled = prompt.isNotBlank(),
                ) { Text("Send") }
            }
        }
    }
}