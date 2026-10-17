package com.msa.lola.model

import android.content.Context
import android.net.Uri
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GgufLocalEngine
import com.msa.lola.engine.ProviderHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AndroidModelLoader(
    context: Context,
    private val engine: GgufLocalEngine,
    private val onModelSwitch: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val _store = GgufModelStore(java.io.File(appContext.filesDir, "models"))

    /** The on-device model store (exposed for the offline model downloader). */
    val store: GgufModelStore get() = _store

    /**
     * Offline deep-dive: true only when THIS APK was compiled with the pinned
     * llama.cpp (LOLA_HAS_LLAMA_CPP). The stub .so (CI branch without the tree,
     * or a local build before provision) loads fine but every model load fails
     * — the Models UI reads this to warn BEFORE a download instead of after.
     */
    fun runtimePackaged(): Boolean = try {
        (engine as? GgufLocalEngine)?.let {
            // The JNI flag, read through the concrete engine's native bridge.
            it.nativeBridgePackaged()
        } ?: true
    } catch (_: Throwable) {
        true
    }

    /**
     * Offline model download (Anam: "need to offline model download") — the
     * curated [ModelCatalog] allow-list; an EXPLICIT user action (fetches the
     * model, never the prompt — LOCAL_ONLY inference still holds after).
     * Progress + cancellation (P45 [Cancellation]); the store validates the
     * GGUF magic and activates the model; a mid-download switch cancels the
     * session exactly as a SAF import does (onModelSwitch).
     */
    suspend fun downloadAndLoad(
        item: ModelCatalogItem,
        downloader: GgufModelDownloader,
        cancellation: Cancellation,
        onProgress: (Long, Long?) -> Unit,
    ): ProviderHealth {
        onModelSwitch()
        // The blocking copy (1 MB chunks) + native load must NOT run on the
        // main thread (ANR) — IO dispatcher; onProgress hops to Main in the UI.
        return withContext(Dispatchers.IO) {
            try {
                val stored = downloader.download(item, _store, cancellation, onProgress)
                engine.loadModel(stored.file.absolutePath)
            } catch (t: DownloadCancelled) {
                ProviderHealth(false, "Model download cancelled")
            } catch (t: Throwable) {
                ProviderHealth(false, "Model download failed: ${t.message ?: "unknown"}")
            }
        }
    }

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