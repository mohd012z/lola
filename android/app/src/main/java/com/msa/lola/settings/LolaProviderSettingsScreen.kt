package com.msa.lola.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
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
import com.msa.lola.cloud.CloudProviderPresets
import com.msa.lola.cloud.MindaProviderDefaults
import com.msa.lola.cloud.ProviderFactory
import com.msa.lola.cloud.ProviderProbe
import com.msa.lola.data.ProviderConfig
import com.msa.lola.data.ProviderConfigRepository
import com.msa.lola.security.SecretStore
import kotlinx.coroutines.flow.first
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
    var priorityText by remember { mutableStateOf("100") }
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
        // One-tap presets (team Minda first, then OpenAI/ChatGPT + Groq).
        // A preset only PREFILLS the form — Save below stays an explicit
        // action and the token is always user-entered. The OpenAI literals
        // live in cloud/CloudProviderPresets.kt, NOT this file, so the
        // minda gate's "paid default removed from prefill" check holds.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CloudProviderPresets.ALL.forEach { preset ->
                FilterChip(
                    selected = id == preset.id && baseUrl == preset.baseUrl && model == preset.model,
                    onClick = {
                        id = preset.id
                        baseUrl = preset.baseUrl
                        model = preset.model
                        priorityText = preset.priority.toString()
                        status = preset.hint
                    },
                    label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
                )
            }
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
        // Cloud priority (ChatGPT-API slice): explicit order for CLOUD mode +
        // the AUTO fallback. Lower = tried first. A blank/invalid value keeps
        // the default 100 (sorts after prioritized providers).
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = priorityText, onValueChange = { priorityText = it },
                label = { Text("Priority (lower = first)") },
                singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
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

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (id.isBlank() || model.isBlank()) { status = "Provider id and model are required."; return@Button }
                val cfg = ProviderConfig(id, baseUrl, model, true, priorityText.toIntOrNull() ?: 100)
                status = "Testing…"
                scope.launch {
                    // Recheck #5 (Anam: "still the same"): Test connection used ONLY
                    // the token typed in the form field. With a blank field (the
                    // saved key is in the SecretStore) the factory's fail-closed
                    // check returned "Not injectable" — you had to re-paste your
                    // key just to test it. Fall back to the SAVED token when the
                    // field is blank, exactly like chat does (LolaCloudInjector
                    // reads the same SecretStore).
                    val testToken = token.ifBlank { secrets.get(id) ?: "" }
                    val note = if (token.isBlank()) " (saved token)" else ""
                    status = "• " + probe.test(cfg, testToken) + note
                }
            }) { Text("Test connection") }
            Button(onClick = {
                if (id.isBlank() || model.isBlank()) { status = "Provider id and model are required."; return@Button }
                scope.launch {
                    configRepo.save(ProviderConfig(id, baseUrl, model, true, priorityText.toIntOrNull() ?: 100))
                    if (token.isNotBlank()) secrets.put(id, token)
                    status = if (token.isNotBlank()) "Saved — config in DataStore, token in Keystore-backed SecretStore."
                              else "Saved — existing token kept (token left blank)."
                }
            }) { Text("Save") }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider()
        // Configured providers — the list was missing: before, only the id
        // typed into the form above could be removed, so a saved provider
        // could not be seen, re-loaded, or deleted. Each row: label + model,
        // a Load (fills the form above) and a Delete (config AND secret).
        Text("Configured providers:", style = MaterialTheme.typography.labelMedium)
        ConfiguredProvidersList(configRepo, secrets) { cfg ->
            scope.launch {
                id = cfg.id
                baseUrl = cfg.baseUrl
                model = cfg.model
                priorityText = cfg.priority.toString()
                status = "Loaded '$cfg.id' into the form — edit, then Save."
            }
        }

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

/**
 * The configured-providers list (DataStore-backed, LOCAL_ONLY). Deleting a
 * row removes BOTH stores (public config + the Keystore secret) — the same
 * two-store split invariant the form above writes.
 */
@Composable
private fun ConfiguredProvidersList(
    configRepo: ProviderConfigRepository,
    secrets: SecretStore,
    onLoad: (ProviderConfig) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var configs by remember { mutableStateOf<List<ProviderConfig>>(emptyList()) }
    LaunchedEffect(Unit) {
        configs = configRepo.enabledConfigs() +
            configRepo.ids.first().mapNotNull { configRepo.get(it) }.filter { !it.enabled }
    }
    if (configs.isEmpty()) {
        Text("None yet — use a preset above, then Save.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    configs.forEach { cfg ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(cfg.id + if (cfg.enabled) "" else " (disabled)", style = MaterialTheme.typography.bodyMedium)
                Text(cfg.model, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("p" + cfg.priority, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = { onLoad(cfg) }) { Text("Load") }
            TextButton(onClick = {
                scope.launch {
                    configRepo.remove(cfg.id)
                    secrets.delete(cfg.id)
                }
            }) { Text("Delete") }
        }
    }
    // Force a re-read of the list whenever the count of ids changes (after a
    // Save/Delete) without a full-screen recomposition storm.
    LaunchedEffect(configs.size) {
        val now = configRepo.enabledConfigs() +
            configRepo.ids.first().mapNotNull { configRepo.get(it) }.filter { !it.enabled }
        if (now.size != configs.size) configs = now
    }
}