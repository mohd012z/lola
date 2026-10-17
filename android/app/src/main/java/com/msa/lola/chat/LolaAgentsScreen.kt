package com.msa.lola.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The multi-agent manager (Anam: "please add multi agents/chat, can create 10
 * agents to identify their work - can select the capability professional
 * type").
 *
 * - Create: name + one of the ten [AgentCapability] professional types →
 *   [AgentProfileStore.add] (cap [MAX_AGENTS], unique names, honest
 *   NameTaken / AtCapacity / InvalidName feedback).
 * - Select: the current agent (tapping a row selects it for this surface —
 *   the bridge stamps it onto every turn and wraps the prompt with its
 *   persona); "No agent" restores the plain prompt byte-for-byte.
 * - Identify their work: each row shows name + capability label; the
 *   conversation bubbles show the agent that produced each answer.
 *
 * Persistence is DataStore (survives relaunch); LOCAL_ONLY (names +
 * capability ids only).
 */
@Composable
fun LolaAgentsScreen(
    store: AgentProfileStore,
    currentAgent: AgentProfile?,
    onSelect: (AgentProfile?) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var agents by remember { mutableStateOf<List<AgentProfile>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var capability by remember { mutableStateOf(AgentCapability.SOFTWARE_ENGINEER) }
    var status by remember { mutableStateOf("Pick a professional type, name the agent, then Create.") }

    LaunchedEffect(Unit) { agents = store.list() }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Agents", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text("Back") }
        }
        Text(
            "${agents.size}/$MAX_AGENTS agents — tap a row to select it for this chat",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Agent name (max 40 chars)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text("Professional capability:", style = MaterialTheme.typography.labelMedium)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AgentCapability.entries.forEach { cap ->
                FilterChip(
                    selected = capability == cap,
                    onClick = { capability = cap; status = "Selected ${cap.label}." },
                    label = { Text(cap.label, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        Button(
            onClick = {
                scope.launch {
                    when (val r = store.add(name, capability)) {
                        is AgentResult.Success -> {
                            agents = store.list()
                            name = ""
                            status = "Created ${r.profile.name} (${r.profile.capability.label})."
                        }
                        is AgentResult.NameTaken ->
                            status = "Name taken — '$r.name' already exists."
                        is AgentResult.AtCapacity ->
                            status = "Limit reached: $MAX_AGENTS agents max — delete one to add another."
                        is AgentResult.InvalidName ->
                            status = "Name must be 1–40 characters."
                    }
                }
            },
        ) { Text("Create agent") }
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedButton(onClick = { onSelect(null) }) {
            Text(if (currentAgent == null) "Selected: no agent (plain prompt)" else "Back to no agent (plain prompt)")
        }

        Text("Current agents:", style = MaterialTheme.typography.labelMedium)
        if (agents.isEmpty()) {
            Text("None yet — create your first above.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        agents.forEach { agent ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                onClick = { onSelect(agent) },
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            agent.name + if (agent == currentAgent) "  (selected)" else "",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(agent.capability.label, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            if (store.remove(agent.id)) {
                                agents = store.list()
                                if (agent == currentAgent) onSelect(null)
                                status = "Deleted ${agent.name}."
                            }
                        }
                    }) { Text("Delete") }
                }
            }
        }
    }
}
