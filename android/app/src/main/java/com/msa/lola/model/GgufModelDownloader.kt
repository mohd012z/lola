package com.msa.lola.model

import com.msa.lola.engine.Cancellation
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Offline-first model DOWNLOAD (Anam: "need to offline model download") — a
 * fresh install currently has no way to get a GGUF on the device except the
 * SAF picker (the file must already be there). This adds a curated, explicit
 * download: pick from the on-device catalog → download (progress + cancel) →
 * store.import validates the GGUF magic + activates it → engine loads.
 *
 * DESIGN:
 * - The catalog is a small, hand-picked allow-list of https huggingface.co
 *   URLs (stable repos, small-enough-for-phone sizes). No arbitrary URL input
 *   → no SSRF-ish surprise; the network call is an EXPLICIT user action
 *   (model download is not a privacy-leak: it fetches the model, never the
 *   prompt — LOCAL_ONLY inference still holds after the download).
 * - [ModelTransport] is a pure-JVM seam (HttpURLConnection) so the download
 *   loop — progress, cancellation, part-file cleanup, magic validation — is
 *   unit-testable on the JVM with a fake stream, no Robolectric needed.
 * - Cancellation follows the P45 [Cancellation] pattern: the counting stream
 *   throws [DownloadCancelled] the moment the token fires, import()'s catch
 *   deletes the .part, and no half-model is ever activated.
 */
data class ModelCatalogItem(
    val id: String,
    val name: String,
    val url: String,
    val approxSizeLabel: String,
)

object ModelCatalog {
    /** Curated small/medium GGUFs (stable HF repos, explicit allow-list). */
    val ALL: List<ModelCatalogItem> = listOf(
        ModelCatalogItem(
            id = "smollm2-135m-q8",
            name = "SmolLM2 135M (Q8_0)",
            url = "https://huggingface.co/ggml-org/SmolLM2-135M-Instruct-gguf/resolve/main/smollm2-135m-instruct.Q8_0.gguf",
            approxSizeLabel = "~130 MB",
        ),
        ModelCatalogItem(
            id = "smollm2-360m-q8",
            name = "SmolLM2 360M (Q8_0)",
            url = "https://huggingface.co/ggml-org/SmolLM2-360M-Instruct-gguf/resolve/main/smollm2-360m-instruct.Q8_0.gguf",
            approxSizeLabel = "~360 MB",
        ),
        ModelCatalogItem(
            id = "qwen25-0.5b-q8",
            name = "Qwen2.5 0.5B Instruct (Q8_0)",
            url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q8_0.gguf",
            approxSizeLabel = "~530 MB",
        ),
        ModelCatalogItem(
            id = "qwen25-1.5b-q4",
            name = "Qwen2.5 1.5B Instruct (Q4_0)",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_0.gguf",
            approxSizeLabel = "~1.0 GB",
        ),
    )
}

/** Thrown when the user cancels a download in flight. */
class DownloadCancelled : Exception("Download cancelled")

/** One open model download: the stream + its declared size (null = unknown). */
data class ModelHttpResult(val stream: InputStream, val contentLength: Long?)

/** Pure-JVM transport seam (the real one is HttpURLConnection; tests fake it). */
interface ModelTransport {
    fun open(item: ModelCatalogItem): ModelHttpResult
}

/** HttpURLConnection GET with redirect-follow (HF resolve → CDN). */
class HttpUrlModelTransport : ModelTransport {
    override fun open(item: ModelCatalogItem): ModelHttpResult {
        val conn = (URL(item.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "lola-aigentic-model-fetch")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                conn.errorStream?.close()
                throw java.io.IOException("HTTP $code for ${item.id}")
            }
            ModelHttpResult(conn.inputStream, conn.contentLength.toLong().takeIf { it >= 0 })
        } catch (t: Throwable) {
            conn.disconnect()
            throw t
        }
    }
}

/**
 * Counts bytes as the store copies them and enforces cancellation: the
 * moment the token is cancelled the next read throws [DownloadCancelled]
 * (import()'s catch then deletes the .part — no half-model survives).
 */
internal class DownloadStream(
    private val source: InputStream,
    private val total: Long?,
    private val cancellation: Cancellation,
    private val onProgress: (Long, Long?) -> Unit,
) : InputStream() {
    private var read = 0L

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (cancellation.cancelled) throw DownloadCancelled()
        val n = source.read(b, off, len)
        if (n < 0) return n
        read += n
        onProgress(read, total)
        return n
    }

    override fun read(): Int {
        val buf = ByteArray(1)
        val n = read(buf, 0, 1)
        return if (n < 0) n else buf[0].toInt() and 0xFF
    }

    override fun close() = source.close()
}

/**
 * Downloads [item] into the [store] (which validates the GGUF magic, renames
 * atomically, and activates it). Blocking — call it off the main thread
 * (the chat model row already launches on its own scope).
 */
class GgufModelDownloader(private val transport: ModelTransport = HttpUrlModelTransport()) {

    fun download(
        item: ModelCatalogItem,
        store: GgufModelStore,
        cancellation: Cancellation,
        onProgress: (Long, Long?) -> Unit,
    ): GgufModelStore.StoredModel {
        require(item.url.startsWith("https://")) { "Model URL must be https" }
        onProgress(0L, null)
        val result = transport.open(item)
        val counting = DownloadStream(result.stream, result.contentLength, cancellation, onProgress)
        val name = item.url.substringAfterLast('/').ifBlank { "${item.id}.gguf" }
        return store.import(name, counting)
    }
}
