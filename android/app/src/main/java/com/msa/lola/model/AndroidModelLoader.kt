package com.msa.lola.model

import android.content.Context
import android.net.Uri
import com.msa.lola.engine.GgufLocalEngine
import com.msa.lola.engine.ProviderHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidModelLoader(
    context: Context,
    private val engine: GgufLocalEngine,
    private val onModelSwitch: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val store = GgufModelStore(java.io.File(appContext.filesDir, "models"))

    private val _status = MutableStateFlow("Checking saved GGUF…")
    val status = _status.asStateFlow()

    private fun describe(file: java.io.File): String =
        "${file.name} · ${file.length() / 1_000_000} MB"

    private fun publish(health: ProviderHealth): ProviderHealth {
        _status.value = health.detail
        return health
    }

    suspend fun importAndLoad(uri: Uri): ProviderHealth = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val name = queryName(uri) ?: "selected.gguf"
        _status.value = "Importing $name…"
        val input = resolver.openInputStream(uri)
            ?: return@withContext publish(ProviderHealth(false, "Unable to open selected model"))
        val stored = try {
            store.import(name, input) { bytes -> _status.value = "Importing $name · ${bytes / 1_000_000} MB copied" }
        } catch (t: Throwable) {
            return@withContext publish(ProviderHealth(false, "Import failed: " + (t.message ?: "Unable to import GGUF model")))
        }
        // P45 (thread P19E, §9 Concurrency): a model switch mid-generation cancels
        // the session it supersedes BEFORE the new model loads — the old generation
        // reports CANCELLED, and no stale response can race the model swap.
        onModelSwitch()
        _status.value = "Imported: ${describe(stored.file)} · loading…"
        val health = engine.loadModel(stored.file.absolutePath)
        publish(health.copy(detail = if (health.ready) "Ready · ${describe(stored.file)}"
            else "Imported · ${describe(stored.file)} · load failed: ${health.detail}"))
    }

    suspend fun restoreActive(): ProviderHealth = withContext(Dispatchers.IO) {
        val active = store.active()
            ?: return@withContext publish(ProviderHealth(false, "No GGUF imported · tap +"))
        _status.value = "Restoring ${describe(active)}…"
        val health = engine.loadModel(active.absolutePath)
        publish(health.copy(detail = if (health.ready) "Ready · ${describe(active)}"
            else "Saved · ${describe(active)} · load failed: ${health.detail}"))
    }

    private fun queryName(uri: Uri): String? {
        val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
        return appContext.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getString(cursor.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME))
        }
    }
}