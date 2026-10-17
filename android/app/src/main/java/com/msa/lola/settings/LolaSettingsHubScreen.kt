package com.msa.lola.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The categorized Settings hub (Anam, 2026-10-17: "create better ui show what
 * is needed, the rest put in setting or category, rearrange all button").
 *
 * The chat screen keeps ONLY what answering needs — the conversation, the
 * composer (Send / Stop / attach), the routing chips (where the answer comes
 * from), the agent toggle, and New chat. Everything else lives here, in
 * categories:
 *
 *   Chat            — font size (A− / A+, the documented editable parameter)
 *   Agents          — manage the up-to-10 professional agents, pick for chat
 *   Models          — current GGUF status + download/import (offline catalog)
 *   Cloud provider  — ChatGPT / Minda / Groq: key, priority, test connection
 *
 * The hub is a full-screen switch rendered by the chat screen (same pattern
 * as the providers/agents screens). It holds NO state of its own: font size
 * is the chat screen's observable (passed in, written through the callback)
 * so the conversation recomposes — the plain-var trap from recheck #2.
 */
@Composable
fun LolaSettingsHubScreen(
    textScale: Float,
    onTextScale: (Float) -> Unit,
    modelStatus: String,
    onManageAgents: () -> Unit,
    onManageModels: () -> Unit,
    onManageProviders: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header: back + title (the plain-row identity the app uses).
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(48.dp)) // balance the header row
        }

        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {

            // ── Chat ────────────────────────────────────────────────────
            Text("Chat", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Font size", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onTextScale((textScale - 0.1f).coerceAtLeast(0.8f)) }) {
                    Text("A−")
                }
                Text(
                    textScale.toString() + "x",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { onTextScale((textScale + 0.1f).coerceAtMost(1.5f)) }) {
                    Text("A+")
                }
            }

            // ── Agents ──────────────────────────────────────────────────
            Text("Agents", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onManageAgents) { Text("Manage agents") }
            Text(
                "Create up to 10 professional agents (doctor, lawyer, coder…) and pick one for the chat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ── Models ──────────────────────────────────────────────────
            Text("Models", style = MaterialTheme.typography.titleMedium)
            Text(
                "• $modelStatus",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onManageModels) { Text("Manage models") }
            Text(
                "Download from the offline catalog (https-only) or import a GGUF file.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ── Cloud provider ──────────────────────────────────────────
            Text("Cloud provider", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = onManageProviders) { Text("Configure cloud providers") }
            Text(
                "ChatGPT (OpenAI) / Minda / Groq — API key, priority order, test connection. CLOUD routing uses them; LOCAL_ONLY never sends data out.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
