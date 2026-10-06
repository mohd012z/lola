package com.msa.lola.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.msa.lola.engine.RoutingMode
import kotlinx.coroutines.launch

@Composable
fun LolaLiveChatScreen(bridge: LolaChatBridge) {
    var prompt by remember { mutableStateOf("") }
    var state: ChatBridgeState by remember { mutableStateOf(ChatBridgeState.Idle) }
    var mode by remember { mutableStateOf(RoutingMode.AUTO) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("LOLA", style = MaterialTheme.typography.headlineMedium)
            Text(mode.name, style = MaterialTheme.typography.labelMedium)
        }

        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            when (val current = state) {
                ChatBridgeState.Idle -> Text("Ask LOLA anything.")
                ChatBridgeState.Loading -> CircularProgressIndicator()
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

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoutingMode.entries.forEach { item ->
                FilterChip(selected = mode == item, onClick = { mode = item }, label = { Text(item.name) })
            }
        }

        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Message") },
            enabled = state !is ChatBridgeState.Loading,
        )
        Button(
            onClick = {
                val submitted = prompt
                state = ChatBridgeState.Loading
                scope.launch {
                    state = bridge.submit(submitted, mode)
                    if (state is ChatBridgeState.Ready) prompt = ""
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = prompt.isNotBlank() && state !is ChatBridgeState.Loading,
        ) { Text("Send") }
    }
}
