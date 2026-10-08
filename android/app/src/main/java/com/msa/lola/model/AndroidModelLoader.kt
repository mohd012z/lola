package com.msa.lola.model

import android.content.Context
import android.net.Uri
import com.msa.lola.engine.GgufLocalEngine
import com.msa.lola.engine.ProviderHealth

class AndroidModelLoader(
    context: Context,
    private val engine: GgufLocalEngine,
    private val onModelSwitch: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val store = GgufModelStore(java.io.File(appContext.filesDir, "models"))

    suspend fun importAndLoad(uri: Uri): ProviderHealth {
        val resolver = appContext.contentResolver
        val name = queryName(uri) ?: "selected.gguf"
        val input = resolver.openInputStream(uri) ?: return ProviderHealth(false, "Unable to open selected model")
        val stored = try {
            store.import(name, input)
        } catch (t: Throwable) {
            return ProviderHealth(false, t.message ?: "Unable to import GGUF model")
        }
        // P45 (thread P19E, §9 Concurrency): a model switch mid-generation cancels
        // the session it supersedes BEFORE the new model loads — the old generation
        // reports CANCELLED, and no stale response can race the model swap.
        onModelSwitch()
        return engine.loadModel(stored.file.absolutePath)
    }

    suspend fun restoreActive(): ProviderHealth {
        val active = store.active() ?: return ProviderHealth(false, "No saved GGUF model")
        return engine.loadModel(active.absolutePath)
    }

    private fun queryName(uri: Uri): String? {
        val projection = arrayOf(android.provider.OpenableColumns.DISPLAY_NAME)
        return appContext.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getString(cursor.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME))
        }
    }
}
