package com.msa.lola.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.msa.lola.chat.LolaChatBridge
import com.msa.lola.chat.LolaAgentsScreen
import com.msa.lola.chat.LolaLiveChatScreen
import com.msa.lola.chat.ModelDialog
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.security.SecretStore
import com.msa.lola.settings.LolaSettingsHubScreen
import com.msa.lola.works.DocumentWorks
import com.msa.lola.works.WorksTabScreen

/**
 * The v2 shell (Anam: "please use lola aigentic ui" — the old WebView app's
 * LAYOUT, not just its colors). The old app (commit 1b640d8, index.html) had a
 * fixed bottom nav — Chat / Works / Models / Plugins / Settings — over a dark
 * navy body. That structure is what was missing from the single-screen app;
 * this shell restores it natively:
 *
 *   Chat      — the conversation (LolaLiveChatScreen, unchanged)
 *   Works     — import a FOLDER; every doc read offline (PDF/OCR/images/office)
 *   Models    — offline model catalog (download/import) + status
 *   Plugins   — the agent tools (local_answer, recall)
 *   Settings  — the categorized hub (font/agents/models/cloud provider)
 *
 * The corpus a Works import reads flows into the Chat tab so a question
 * answers about the imported folder. Every tab reuses the existing, gated
 * screens — no chat logic is duplicated.
 */
@Composable
fun LolaV2Shell(
    bridge: LolaChatBridge,
    modelLoader: AndroidModelLoader,
    configRepo: ProviderConfigRepository,
    secrets: SecretStore,
    factory: ProviderFactory,
) {
    var tab by remember { mutableIntStateOf(0) }
    // Works corpus, handed to the Chat tab when the user picks "Ask about
    // these documents" (the chat then answers against the imported folder).
    var worksCorpus by remember { mutableStateOf<DocumentWorks.Corpus?>(null) }
    var showModelsPage by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    // The agents manager (reached from the Settings tab) — full-screen with its
    // own Back (the hub's onManageAgents can't deep-link into the chat tab).
    var showAgents by remember { mutableStateOf(false) }
    var selectedAgent by remember { mutableStateOf(bridge.selectedAgent) }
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

    // Full-screen switch: the categorized Settings hub (chat + models tabs
    // are still reachable from its categories).
    if (showSettings) {
        LolaSettingsHubScreen(
            textScale = 1f,
            onTextScale = {},
            modelStatus = "see Models tab",
            onManageAgents = { showSettings = false; showAgents = true },
            onManageModels = { showSettings = false; tab = 2 },
            onManageProviders = { showSettings = false },
            onBack = { showSettings = false },
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> LolaLiveChatScreen(
                    bridge, modelLoader, configRepo, secrets, factory,
                    worksCorpus = worksCorpus,
                )
                1 -> WorksTabScreen { corpus ->
                    worksCorpus = corpus
                    tab = 0
                }
                2 -> ModelCatalogPage(modelLoader, showModelsPage) { showModelsPage = it }
                3 -> PluginsPage()
                else -> SettingsTabEntry(onOpen = { showSettings = true })
            }
        }
        BottomNav(tab = tab) { tab = it }
    }
}

/** The old app's fixed bottom nav — 5 equal tabs, accent on the active one. */
@Composable
private fun BottomNav(tab: Int, onTab: (Int) -> Unit) {
    val items = listOf("Chat", "Works", "Models", "Plugins", "Settings")
    Row(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        items.forEachIndexed { i, label ->
            NavItem(label, selected = tab == i, onClick = { onTab(i) },
                modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavItem(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(vertical = 2.dp).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 10.dp)
                .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        )
    }
}

/** The Models tab — the offline catalog (the ModelDialog) as the tab body. */
@Composable
private fun ModelCatalogPage(
    modelLoader: AndroidModelLoader,
    showPage: Boolean,
    setShowPage: (Boolean) -> Unit,
) {
    var modelStatus by remember { mutableStateOf("No GGUF model loaded") }
    Box(Modifier.fillMaxSize()) {
        if (showPage) {
            ModelDialog(
                modelLoader,
                modelStatus,
                onStatus = { modelStatus = it },
                onDismiss = { setShowPage(false) },
            )
        } else {
            ModelsPlaceholder(onOpen = { setShowPage(true) })
        }
    }
}

@Composable
private fun ModelsPlaceholder(onOpen: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Models", style = MaterialTheme.typography.headlineMedium)
        Text(
            "The offline model that answers when there is no cloud (or you choose LOCAL_ONLY). Download from the curated https-only catalog or import a .gguf file.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onOpen) { Text("Manage models") }
    }
}

/** The Plugins tab — the agent's tools (what the cloud agent can call). */
@Composable
private fun PluginsPage() {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Plugins", style = MaterialTheme.typography.headlineMedium)
        Text(
            "The tools the agent can use when it runs a task. Each runs on-device (the cloud only plans; lola's tools execute).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PluginRow("local_answer", "Ask the on-device (offline GGUF) engine to answer or compute something.")
        PluginRow("recall", "Recall the current bounded conversation memory (prior turns).")
        Text(
            "More plugins (browser, files, code runner) land as their backends are added.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PluginRow(name: String, desc: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(desc, style = MaterialTheme.typography.bodySmall)
    }
}

/** The Settings tab entry — opens the categorized hub full-screen. */
@Composable
private fun SettingsTabEntry(onOpen: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Chat (font), Agents, Models, Cloud provider — organized by category.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onOpen) { Text("Open settings") }
    }
}
