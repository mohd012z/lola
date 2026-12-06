package com.msa.lola.telegram

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun RemoteGgufPanel(bridge: RemoteGgufBridge) {
    val status by bridge.status.collectAsState()
    var show by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        TextButton(onClick = { show = true }) { Text("Telegram GGUF") }
        Text(status, modifier = Modifier.weight(1f).padding(top = 12.dp))
        TextButton(onClick = { bridge.stop() }) { Text("Stop") }
    }
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false; token = ""; error = "" },
            title = { Text("Local inference gateway") },
            text = {
                Column {
                    Text("Enable only your trusted staging gateway. Telegram prompts are processed on this device; responses return through that gateway. Keep LOLA open.")
                    OutlinedTextField(endpoint, { endpoint = it }, label = { Text("wss:// gateway/device") }, singleLine = true)
                    OutlinedTextField(token, { token = it }, label = { Text("Device secret") },
                        visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        bridge.start(endpoint, token)
                        token = ""; error = ""; show = false
                    } catch (_: Exception) {
                        error = "Enter a valid secure gateway URL and device secret."
                    }
                }) { Text("Connect") }
            },
            dismissButton = { TextButton(onClick = { show = false; token = ""; error = "" }) { Text("Cancel") } }
        )
    }
}
