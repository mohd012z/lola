package com.msa.lola.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.msa.lola.engine.Cancellation
import com.msa.lola.model.AndroidModelLoader
import com.msa.lola.model.GgufModelDownloader
import com.msa.lola.model.ModelCatalog
import kotlinx.coroutines.launch

/**
 * The Models dialog (Anam: "need to offline model download") — the one place
 * a model gets onto the device, two honest paths:
 * - **Download** (curated [ModelCatalog] allow-list, explicit action, https
 *   only): live progress + Cancel (P45 Cancellation — a cancelled download
 *   deletes the .part; no half-model is ever activated).
 * - **Import file** (SAF picker — the pre-existing path for a .gguf already
 *   on the device).
 * After either, the model is loaded into the local engine (on-device
 * inference; the download fetches the MODEL, never the prompt — LOCAL_ONLY
 * inference still holds once it is on the device).
 */
@Composable
fun ModelDialog(
    modelLoader: AndroidModelLoader,
    modelStatus: String,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf<String?>(null) } // item id in flight
    var downloaded by remember { mutableStateOf(0L) }
    var total by remember { mutableStateOf<Long?>(null) }

    // Offline deep-dive: an APK built without the pinned llama.cpp tree carries
    // the STUB runtime (loads fine, but nativeLoadModel always returns false).
    // Surface the runtime state up front so "offline doesn't work" is never
    // silent — the user sees WHY before burning 100 MB on a download.
    var runtimeAvailable by remember { mutableStateOf(modelLoader.runtimePackaged()) }
    LaunchedEffect(Unit) {
        // Refresh off the main thread (the loader reads the JNI flag).
        runtimeAvailable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            modelLoader.runtimePackaged()
        }
    }

    // SAF import (the pre-existing "Select GGUF" path).
    val modelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val health = modelLoader.importAndLoad(uri)
            onStatus(health.detail)
            if (health.ready) onDismiss()
        }
    }

    fun startDownload(id: String) {
        val item = ModelCatalog.ALL.firstOrNull { it.id == id } ?: return
        val token = Cancellation()
        DownloadTokens.register(id, token)
        downloading = id
        downloaded = 0
        total = null
        scope.launch {
            val health = modelLoader.downloadAndLoad(
                item = item,
                downloader = GgufModelDownloader(),
                cancellation = token,
                onProgress = { r, t ->
                    downloaded = r
                    total = t
                    val label = if (t != null && t > 0) {
                        "Downloading ${item.name}: ${(r * 100 / t)}%"
                    } else {
                        "Downloading ${item.name}: ${r / (1024 * 1024)} MB"
                    }
                    onStatus(label)
                },
            )
            downloading = null
            onStatus(health.detail)
            if (health.ready) onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Models") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(modelStatus, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!runtimeAvailable) {
                    // The stub runtime: a download would succeed but every model
                    // load would fail — say so NOW (offline deep-dive).
                    Text(
                        "This build does not include the on-device inference engine — a downloaded model cannot run on this device. " +
                            "Use cloud providers (Settings → Cloud provider) for now, or install a build with the offline engine.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text("Download an offline model (explicit, https allow-list):",
                    style = MaterialTheme.typography.labelMedium)
                ModelCatalog.ALL.forEach { item ->
                    val inFlight = downloading == item.id
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium)
                            Text(item.approxSizeLabel, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (inFlight) {
                            TextButton(onClick = {
                                DownloadTokens.cancel(item.id)
                            }) { Text("Cancel") }
                        } else {
                            Button(onClick = { startDownload(item.id) },
                                enabled = downloading == null) { Text("Download") }
                        }
                    }
                    if (inFlight) {
                        val frac = if (total != null && total!! > 0) downloaded.toFloat() / total!! else null
                        LinearProgressIndicator(
                            progress = { frac ?: 0.5f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                OutlinedButton(onClick = { modelPicker.launch(arrayOf("application/octet-stream", "application/*")) }) {
                    Text("Import a .gguf from this device")
                }
                Text("The download fetches the model only — prompts never leave the device (LOCAL_ONLY inference).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Download cancellation tokens (one per in-flight item). The dialog holds at
 * most one download at a time (button gating); the token is what the Cancel
 * button fires — the P45 Cancellation pattern (counting stream throws
 * DownloadCancelled on the next read; the .part is deleted by the store).
 */
object DownloadTokens {
    private var current: Cancellation? = null
    fun register(id: String, token: Cancellation) { current = token }
    fun cancel(id: String) { current?.cancel() }
}
