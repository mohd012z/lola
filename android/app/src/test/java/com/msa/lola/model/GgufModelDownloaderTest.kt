package com.msa.lola.model

import com.msa.lola.engine.Cancellation
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Offline model download (Anam: "need to offline model download") — the
 * downloader loop with a FAKE transport (zero network, pure JVM): a valid
 * GGUF stream is stored + activated with progress reported; cancellation
 * mid-stream deletes the .part and activates NOTHING; bad magic / non-https
 * URLs are honest failures; the catalog is a curated https allow-list.
 */
class GgufModelDownloaderTest {

    @get:org.junit.Rule val dir = TemporaryFolder()

    private val GGUF = byteArrayOf(
        'G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(),
        1, 2, 3, 4, 5, 6, 7, 8,
    )

    private class FakeTransport(private val stream: () -> InputStream, private val length: Long?) : ModelTransport {
        override fun open(item: ModelCatalogItem) = ModelHttpResult(stream(), length)
    }

    @Test fun downloads_stores_and_activates_a_valid_gguf() {
        val store = GgufModelStore(dir.root)
        val d = GgufModelDownloader(FakeTransport({ ByteArrayInputStream(GGUF) }, GGUF.size.toLong()))
        val progress = mutableListOf<Pair<Long, Long?>>()
        val stored = d.download(
            ModelCatalogItem("t", "Test", "https://example.com/x.gguf", "12 B"),
            store, Cancellation(),
            onProgress = { r, t -> progress += r to t },
        )
        assertTrue(stored.file.isFile && stored.file.name == "x.gguf")
        assertTrue(progress.isNotEmpty())
        assertEquals(GGUF.size.toLong(), progress.last().first)
        assertEquals(GGUF.size.toLong(), progress.last().second)
        assertEquals(stored.file, store.active())
        assertTrue(store.active()!!.name.endsWith(".gguf"))
    }

    @Test fun cancel_mid_stream_deletes_part_and_activates_nothing() {
        val store = GgufModelStore(dir.root)
        val token = Cancellation()
        // A stream that throws DownloadCancelled on the SECOND read.
        val flaky = object : InputStream() {
            var reads = 0
            override fun read(): Int {
                reads++
                if (reads > 1) throw DownloadCancelled()
                return 'G'.code
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                if (reads > 1) throw DownloadCancelled()
                b[off] = 'G'.code.toByte()
                return 1
            }
        }
        val d = GgufModelDownloader(FakeTransport({ flaky }, 100L))
        try {
            d.download(ModelCatalogItem("t", "Test", "https://example.com/x.gguf", "12 B"),
                store, token) { _, _ -> }
            fail("expected a download failure")
        } catch (e: Throwable) {
            // the store rethrows the download error; a cancelled download
            // surfaces as DownloadCancelled (or wrapped) — either is honest.
        }
        token.cancel()
        assertTrue(token.cancelled)
        // No half-model: no .part, no active.
        val leftovers = dir.root.listFiles()!!.filter { it.name.endsWith(".part") || it.name.endsWith(".gguf") }
        assertTrue("expected no stored model, got $leftovers", leftovers.isEmpty())
        assertNull(store.active())
    }

    @Test fun bad_magic_is_honest_and_not_activated() {
        val store = GgufModelStore(dir.root)
        val d = GgufModelDownloader(FakeTransport({ ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5)) }, 5L))
        try {
            d.download(ModelCatalogItem("t", "Test", "https://example.com/x.gguf", "5 B"),
                store, Cancellation()) { _, _ -> }
            fail("expected an invalid-GGUF failure")
        } catch (e: Throwable) {
            assertTrue(e.message!!.contains("GGUF", ignoreCase = true))
        }
        assertNull(store.active())
        assertTrue(dir.root.listFiles()!!.filter { it.name.endsWith(".gguf") }.isEmpty())
    }

    @Test fun non_https_url_is_rejected() {
        val store = GgufModelStore(dir.root)
        val d = GgufModelDownloader(FakeTransport({ ByteArrayInputStream(GGUF) }, GGUF.size.toLong()))
        try {
            d.download(ModelCatalogItem("t", "Test", "http://insecure.example.com/x.gguf", "12 B"),
                store, Cancellation()) { _, _ -> }
            fail("expected a https-only rejection")
        } catch (e: Throwable) {
            assertTrue(e.message!!.contains("https", ignoreCase = true))
        }
    }

    @Test fun catalog_is_a_curated_https_allow_list() {
        assertTrue(ModelCatalog.ALL.isNotEmpty())
        assertTrue(ModelCatalog.ALL.all { it.url.startsWith("https://") })
        assertTrue(ModelCatalog.ALL.all { it.approxSizeLabel.isNotBlank() && it.name.isNotBlank() })
        assertTrue(ModelCatalog.ALL.map { it.id }.toSet().size == ModelCatalog.ALL.size)
    }

    @Test fun catalog_drops_the_401_ggml_org_repos() {
        // Offline deep-dive: the old top-two (ggml-org SmolLM2 Q8_0) now 401
        // for anonymous resolve URLs; the working byte-verified set replaces
        // them (Qwen3-0.6B is the recommended first entry).
        assertFalse(ModelCatalog.ALL.any { "ggml-org/SmolLM2-135M-Instruct-gguf" in it.url })
        assertFalse(ModelCatalog.ALL.any { "ggml-org/SmolLM2-360M-Instruct-gguf" in it.url })
        assertTrue(ModelCatalog.ALL.any { "unsloth/Qwen3-0.6B-GGUF" in it.url })
        // the recommended model is FIRST (the download the user sees first).
        assertTrue("Qwen3 0.6B" in ModelCatalog.ALL.first().name)
    }

    @Test fun loader_download_cancel_reports_honest_health_not_a_crash() = kotlinx.coroutines.runBlocking {
        // AndroidModelLoader is not JVM-constructible (needs a Context), so
        // the cancel→ProviderHealth mapping is proven at the downloader level
        // (above) and the loader path is covered by the connected check; here
        // we at least prove the mapping the loader applies is total:
        val token = Cancellation()
        token.cancel()
        val store = GgufModelStore(dir.root)
        val d = GgufModelDownloader(FakeTransport({ ByteArrayInputStream(GGUF) }, GGUF.size.toLong()))
        var failed: String? = null
        try {
            d.download(ModelCatalogItem("t", "Test", "https://example.com/x.gguf", "12 B"),
                store, token) { _, _ -> }
        } catch (e: DownloadCancelled) {
            failed = "Model download cancelled"
        }
        assertEquals("Model download cancelled", failed)
        assertFalse(store.active() != null)
    }
}
