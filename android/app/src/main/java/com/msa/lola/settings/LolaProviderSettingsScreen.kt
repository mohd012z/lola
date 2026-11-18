package com.msa.lola.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.msa.lola.cloud.FreeLlmPresets
import com.msa.lola.cloud.MindaProviderDefaults
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.cloud.ProviderProbe
import com.msa.lola.data.ProviderConfig
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.security.SecretStore
import kotlinx.coroutines.launch

/**
 * P42 — provider settings screen (architecture §5). Writes the two stores
 * SEPARATELY: public config → [ProviderConfigRepository] (DataStore), token →
 * [SecretStore] (Keystore AES-GCM). The token input is masked and is NEVER
 * echoed back from storage; saving with a blank token keeps the existing secret.
 *
 * This screen does not inject providers itself — the composition root
 * (MainActivity) re-injects on every config change, so Save flows into the
 * controller with no restart.
 */
@Composable
fun LolaProviderSettingsScreen(
    configRepo: ProviderConfigRepository,
    secrets: SecretStore,
    factory: ProviderFactory,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf(MindaProviderDefaults.ID) }
    var baseUrl by remember { mutableStateOf(MindaProviderDefaults.BASE_URL) }
    var model by remember { mutableStateOf(MindaProviderDefaults.MODEL) }
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Enter a provider to configure cloud injection.") }

    val probe = remember(factory) { ProviderProbe(factory) }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Cloud Provider", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text("Back") }
        }
        OutlinedTextField(
            value = id, onValueChange = { id = it }, label = { Text("Provider id") },
            modifier = Modifier.fillMaxWidth(), enabled = id.isNotBlank(),
        )
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("Base URL (https)") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = model, onValueChange = { model = it }, label = { Text("Model") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = token, onValueChange = { token = it }, label = { Text("API token") },
                placeholder = { Text("never stored in plaintext") },
                singleLine = true, modifier = Modifier.weight(1f),
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            IconButton(onClick = { showToken = !showToken }) {
                Text(if (showToken) "HIDE" else "SHOW", style = MaterialTheme.typography.labelSmall)
            }
        }

        // P49: free-tier one-tap prefills (Minda pattern — fills the form;
        // Save is still an explicit action). The preset also seeds the
        // in-app quota pacing for that provider (FreeLlmPresets.quotaFor).
        Text("Presets (one tap fills the form):", style = MaterialTheme.typography.labelMedium)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FreeLlmPresets.ALL.forEach { preset ->
                FilterChip(
                    selected = id == preset.id,
                    onClick = {
                        id = preset.id
                        baseUrl = preset.baseUrl
                        model = preset.model
                        status = preset.note
                    },
                    label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (id.isBlank() || model.isBlank()) { status = "Provider id and model are required."; return@Button }
                val cfg = ProviderConfig(id, baseUrl, model, true)
                status = "Testing…"
                scope.launch {
                    status = "• " + probe.test(cfg, token)
                }
            }) { Text("Test connection") }
            Button(onClick = {
                if (id.isBlank() || model.isBlank()) { status = "Provider id and model are required."; return@Button }
                scope.launch {
                    configRepo.save(ProviderConfig(id, baseUrl, model, true))
                    if (token.isNotBlank()) secrets.put(id, token)
                    status = if (token.isNotBlank()) "Saved — config in DataStore, token in Keystore-backed SecretStore."
                              else "Saved — existing token kept (token left blank)."
                }
            }) { Text("Save") }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider()
        Text("Remove a provider (deletes config AND secret):", style = MaterialTheme.typography.labelMedium)
        Text(
            if (id.isBlank()) "No provider id entered" else "Remove '$id'",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = {
            if (id.isBlank()) return@OutlinedButton
            scope.launch {
                configRepo.remove(id)
                secrets.delete(id)
                status = "Removed '$id' — config and secret deleted."
            }
        }, enabled = id.isNotBlank()) { Text("Remove") }
    }
}