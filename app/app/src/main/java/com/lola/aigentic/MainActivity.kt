package com.lola.aigentic

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import android.os.PowerManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * LOLA Aigentic — the portable Android runtime (v2 shell).
 *
 * WebView UI backed by a testable Kotlin kernel:
 *  - [ModelStore] + [Gguf]: GGUF import from Android storage (SAF) with a
 *    progress callback, sha256 provenance, and explicit ACTIVATION
 *    (the envelope's local rungs bind to the active model).
 *  - [Envelope]: capability envelope for this runtime.
 *  - [Preferences]: font/TTS/template/instruction/chat-style.
 *  - [ProviderStore]/[ChatClient]/[WorksStore]/[ChatLog]: the plugin layer —
 *    OpenAI-compatible providers (the only path for L7-external chat),
 *    file workspaces, and persisted conversations.
 *
 * Threading discipline — the v1 bug was calling a WebView method from the
 * JavaScriptBridge thread. The rule here:
 *   - @JavascriptInterface methods that RETURN a value do their work
 *     directly on the calling thread (pure file I/O + thread-safe
 *     SharedPreferences) and return synchronously.
 *   - Only WebView calls (evaluateJavascript), Toasts, TTS, and picker
 *     launches are posted to the UI thread via [ui].
 *   - Long work (imports, chat) runs on worker threads and surfaces state
 *     through @Volatile fields that the UI polls via [Bridge.importState].
 */
@SuppressLint("SetJavaScriptEnabled")
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var modelStore: ModelStore
    private lateinit var providerStore: ProviderStore
    private lateinit var worksStore: WorksStore
    private lateinit var chatSessions: ChatSessions
    private val chatClient = ChatClient()
    private val chatAgent: ChatAgent by lazy {
        val tools: AgentTools = agentTools()
        ChatAgent(chatClient, tools)
    }

    /** Main WebView and voice share the audited JVM ChatRunner pipeline. */
    private val workIndexBridge by lazy { WorkIndexBridge(File(filesDir, "work-ocr")) }
    private val chatRunner: ChatRunner by lazy {
        ChatRunner(
            store = providerStore,
            sessions = chatSessions,
            client = chatClient,
            agentFactory = { chatAgent },
            template = { prefs.template },
            workContext = { workContext() },
            statusLine = { "" },
            newSessionWorkId = { activeWork },
            localWorkSearch = { query, workId ->
                if (workId == null) "[LOCAL DOCUMENT SEARCH] This chat is not bound to a Work."
                else {
                    if (workIndexBridge.state(workId).phase == "NOT_INDEXED") workIndexBridge.rebuild(workId)
                    workIndexBridge.search(workId, query)
                }
            },
        )
    }

    /** Auto CPU throttling: one heavy job at a time; yield while the SoC
     *  reports thermal pressure or the device is idle. */
    private val powerManager by lazy { getSystemService(Context.POWER_SERVICE) as PowerManager }
    private val workGate = WorkGate({ pressureLevel() })
    @Volatile private var prefs: Preferences = Preferences()
    private var tts: android.speech.tts.TextToSpeech? = null

    @Volatile private var activeModelId: String? = null
    @Volatile private var activeWork: String? = null
    // Request-owned workspace: agent file/folder tools must not silently switch
    // to a different work while a chat is running.
    private class RequestWork(val id: String?)
    private val requestWork = ThreadLocal<RequestWork>()
    private fun currentRequestWorkId(): String? {
        val snapshot = requestWork.get()
        return if (snapshot == null) activeWork else snapshot.id
    }
    @Volatile private var activeSession: String? = null
    private var lastChat = 0L

    @Volatile private var importState: String? = null   // null=done, else phase text
    @Volatile private var importPct = -1
    @Volatile private var chatPending = false
    private val chatDispatchGate = java.util.concurrent.atomic.AtomicBoolean(false)

    // -- HuggingFace recommended GGUF catalog + download ----------------------
    data class RecModel(val id: String, val name: String, val repo: String,
                        val file: String, val approxBytes: Long, val note: String)

    /** Curated small models — all fit comfortably on a phone's storage;
     *  recommended for local inference servers (Ollama/llama.cpp). */
    // Every URL here verified live against huggingface.co (resolve/main)
    // with a ranged GET (206) on 2026-10-04; sizes are the exact
    // content-lengths from the HF API — not estimates.
    val RECOMMENDED_MODELS: List<RecModel> = listOf(
        RecModel("qwen25-coder-05b", "Qwen2.5-Coder 0.5B", "Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF", "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf", 491_400_064L, "code-capable; fits most phones"),
        RecModel("tinyllama-11b", "TinyLlama 1.1B (chat)", "TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF", "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf", 668_788_096L, "validated in CI; the reference 1.1B"),
        RecModel("llama32-1b", "Llama 3.2 1B", "lmstudio-community/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-Q4_K_M.gguf", 807_690_688L, "Meta 3.2 small instruct"),
        RecModel("qwen25-15b-instruct", "Qwen2.5 1.5B Instruct", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", 1_117_320_736L, "strong general chat; Q4_K_M"),
        RecModel("gemma3-4b-it", "Gemma 3 4B IT", "ggml-org/gemma-3-4b-it-GGUF", "gemma-3-4b-it-Q4_K_M.gguf", 2_489_757_856L, "best quality here; official ggml-org build")
    )

    @Volatile private var hfDownloadState: String? = null   // null=done, else phase
    @Volatile private var hfDownloadPct = -1
    @Volatile private var hfDownloadTotal = -1L
    @Volatile private var hfDownloadBytes = 0L

    // -- Bundled in-repo model (GitHub LFS, public repo, no token needed) ------
    data class BundledModel(val id: String, val name: String, val repo: String,
                            val path: String, val sha256: String, val sizeBytes: Long)
    /** Qwen2.5-Coder 0.5B (Q4_K_M) committed to the repo via Git LFS.
     *  Public repo => downloadable from the phone unauthenticated via the
     *  GitHub LFS media URL. sha256 verified after download (never trust the
     *  wire). Branch order: main first, then the PR branch until merged. */
    val BUNDLED_MODELS: List<BundledModel> = listOf(
        BundledModel(
            id = "qwen25-coder-05b",
            name = "Qwen2.5-Coder 0.5B (bundled in repo)",
            repo = "mohd012z/lola",
            path = "app/models/qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            sha256 = "1d9614638d18024d0fbb36575a15f1302a3adf044df10345688ec4f6e1c4ff32",
            sizeBytes = 491_400_064L
        )
    )
    private val BUNDLED_BRANCHES = listOf("main", "feat/portable-apk-v1")

    @Volatile private var bundledState: String? = null
    @Volatile private var bundledPct = -1
    @Volatile private var bundledBytes = 0L
    @Volatile private var chatError: String? = null
    private var splashOnLoad: (() -> Unit)? = null

    private val pickGguf = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> if (uri != null) ui { startImport(uri) } }

    @Volatile private var offlineOcrResult = "No PDF scanned yet"
    @Volatile private var offlineOcrBusy = false
    private val pickOfflinePdf = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && !offlineOcrBusy) {
            offlineOcrBusy = true
            offlineOcrResult = "Scanning first PDF page offline..."
            Thread {
                offlineOcrResult = try {
                    OfflinePdfOcr.scan(this, uri, 1).ifBlank { "(No Latin text detected on page 1)" }
                } catch (e: Exception) { "OCR failed: " + (e.message ?: "unknown error") }
                offlineOcrBusy = false
            }.start()
        }
    }

    private val pickWorkFiles = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> -> if (uris.isNotEmpty()) ui { addFilesToWork(uris) } }

    private val pickWorkFolder = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) ui {
            importFolderToWork(uri)
            webView.evaluateJavascript("refreshWorks();", null)
        } else toast("Folder selection cancelled — no changes made")
    }

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok -> if (ok) beginVoiceListening() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        live = this
        // Branded splash: identifies LOLA on launch (system splash API 31+;
        // windowBackground fallback API 24-30). Kept until the WebView's first
        // real frame so the user always sees the mark, never a blank flash.
        val splash = installSplashScreen()
        splash.setKeepOnScreenCondition { true }
        splashOnLoad = { splash.setKeepOnScreenCondition { false } }
        val modelsDir = File(filesDir, "models")
        modelStore = ModelStore(modelsDir)
        activeModelId = ModelStore.loadActiveModelId(modelsDir)?.takeIf { modelStore.get(it) != null }
        providerStore = ProviderStore(File(filesDir, "providers"))
        worksStore = WorksStore(File(filesDir, "works"))
        // Cleanup only old abandoned .part and orphan .name import artifacts.
        // Keep recent in-progress streams and every committed Work file intact.
        runCatching { worksStore.recoverInterruptedImports() }
        chatSessions = ChatSessions(File(filesDir, "chat"))
        activeSession = chatSessions.list().firstOrNull()?.id
        prefs = loadPrefs()
        // API 33+: ask once for the notification the overlay service shows.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        val storedWork = getSharedPreferences("lola", Context.MODE_PRIVATE).getString("activeWork", null)
        activeWork = storedWork?.takeIf { worksStore.works().any { (it["id"] as String) == storedWork } }
            ?: worksStore.works().firstOrNull()?.let { it["id"] as String }
        initTts()
        setContentView(buildWebView())
        registerThermal()
    }

    /** Map OS signals to a 0..4 pressure level (0=none, 2+ => we yield).
     *  Uses the signals this build's SDK exposes: device-idle (doze) and
     *  low battery. (ThermalManager is API 29+ on devices but absent from
     *  this stub SDK, so it is intentionally not referenced at compile time.) */
    private fun pressureLevel(): Int {
        val idle = runCatching { powerManager.isDeviceIdleMode }.getOrDefault(false)
        val low = runCatching {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val cap = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
                .getOrNull()
            cap != null && cap <= 15
        }.getOrDefault(false)
        return if (idle || low) 2 else 0
    }

    private fun registerThermal() { /* pressureLevel() polls the OS directly */ }

    override fun onDestroy() {
        runCatching { workIndexBridge.close() }
        runCatching { speechRecognizer?.destroy() }
        tts?.shutdown()
        if (live === this) live = null
        super.onDestroy()
    }

    private fun buildWebView(): WebView {
        webView = WebView(this).apply {
            settings.apply {
                // JavaScript is required for the trusted android_asset UI.
                // Never let a file/preview frame escalate into reading other
                // file:// origins or making cross-origin requests.
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                setGeolocationEnabled(false)
            }
            addJavascriptInterface(Bridge(), "Lola")
            // window.prompt() in the Work manager requires a WebChromeClient.
            webChromeClient = android.webkit.WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    splashOnLoad?.invoke()
                }
            }
        }
        webView.loadUrl(UI_HTML)
        return webView
    }

    // -- threading -------------------------------------------------------------

    private fun ui(block: () -> Unit) = runOnUiThread { block() }
    private fun toast(msg: String) = ui { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    // -- TTS ---------------------------------------------------------------------

    private fun initTts() {
        tts = android.speech.tts.TextToSpeech(this) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) tts?.language =
                java.util.Locale.getDefault()
        }
    }

    private fun ttsSpeak(text: String) {
        val t = tts ?: return
        if (!prefs.ttsEnabled) return
        t.setSpeechRate(prefs.ttsRate)
        t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "lola")
    }

    // -- prefs ---------------------------------------------------------------------

    private fun loadPrefs(): Preferences =
        getSharedPreferences("lola", Context.MODE_PRIVATE).getString("active", null)
            ?.let { runCatching { Preferences.fromJson(it) }.getOrNull() } ?: Preferences()

    private fun savePrefs() {
        getSharedPreferences("lola", Context.MODE_PRIVATE).edit()
            .putString("active", prefs.toJson()).apply()
    }

    private fun saveActiveWork(workId: String?) {
        getSharedPreferences("lola", Context.MODE_PRIVATE).edit()
            .putString("activeWork", workId).apply()
    }

    /** MUST run on the UI thread (WebView contract). */
    private fun applyFontSize() {
        webView.evaluateJavascript(
            "document.documentElement.style.setProperty('--fs', '${prefs.fontSize}px');", null
        )
    }

    // -- GGUF import with progress ---------------------------------------------------

    /** The HuggingFace API token, if the user saved a 'huggingface' provider.
     *  Used for authenticated model downloads (gated repos need it). */
    private fun hfToken(): String {
        val p = providerStore.list().firstOrNull { it.format == "huggingface" && it.enabled }
            ?: providerStore.list().firstOrNull { it.format == "huggingface" }
        return p?.apiKey?.takeIf { it.isNotBlank() } ?: ""
    }

    private fun hfUrl(repo: String, file: String): String =
        "https://huggingface.co/$repo/resolve/main/$file"

    /** Download a recommended model from HuggingFace (token-authenticated
     *  when an huggingface provider is configured), then import it. */
    private fun startHfDownload(rec: RecModel) {
        if (hfDownloadState != null) {
            toast("Already downloading a model — wait for it to finish")
            return
        }
        if (!workGate.begin("hf-download", 0)) {
            toast("Busy — wait for the current process, then retry")
            return
        }
        hfDownloadState = "resolving"
        hfDownloadPct = -1
        Thread {
            val tmp = try {
                val url = hfUrl(rec.repo, rec.file)
                val hdrs = mutableMapOf<String, String>()
                val tok = hfToken()
                if (tok.isNotBlank()) hdrs["Authorization"] = "Bearer $tok"
                val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    hdrs.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                val code = conn.responseCode
                if (code == 401 || code == 403) {
                    throw java.io.IOException("HuggingFace refused (HTTP $code) — is your hf_ token valid and does it have access to ${rec.repo}?")
                }
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.readText()?.take(200) ?: ""
                    throw java.io.IOException("HuggingFace HTTP $code — $err")
                }
                val len = conn.contentLength.toLong()
                hfDownloadTotal = if (len > 0) len else rec.approxBytes
                val f = File(cacheDir, "hf_" + rec.file)
                conn.inputStream.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(1024 * 512)
                        var got = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            hfDownloadBytes = got
                            if (len > 0) hfDownloadPct = (got * 100 / len).toInt() else hfDownloadPct = -1
                        }
                    }
                }
                conn.disconnect()
                f
            } catch (e: Exception) {
                hfDownloadState = null; hfDownloadPct = -1; workGate.end()
                toast("HF download failed: " + e.message)
                return@Thread
            }
            try {
                val rec2 = modelStore.importModel(
                    tmp,
                    modelId = rec.id,
                    filename = rec.file,
                    onProgress = { phase, pct -> hfDownloadState = phase; hfDownloadPct = pct },
                    onYield = { workGate.maybeThrottle() }
                )
                tmp.delete()
                ui {
                    activeModelId = rec2.modelId
                    ModelStore.saveActiveModelId(File(filesDir, "models"), rec2.modelId)
                }
                toast("Downloaded + imported " + rec2.modelId + " — set as active")
            } catch (e: Exception) {
                tmp.delete()
                toast("Import failed: " + e.message)
            } finally {
                hfDownloadState = null
                hfDownloadPct = -1
                workGate.end()
            }
        }.start()
    }

    private fun startImport(uri: Uri) {
        if (importState != null) return
        if (!workGate.begin("import", 0)) {
            toast("Busy — wait for the current process, then retry")
            return
        }
        importState = "copying"
        importPct = -1
        Thread {
            val tmp = try {
                val ext = uri.lastPathSegment?.let { n ->
                    val dot = n.lastIndexOf('.'); if (dot >= 0) n.substring(dot) else ".gguf"
                } ?: ".gguf"
                val f = File(cacheDir, "gguf_import$ext")
                contentResolver.openInputStream(uri)?.use { input ->
                    f.outputStream().use { out -> input.copyTo(out, 1024 * 1024) }
                } ?: throw java.io.IOException("cannot open $uri")
                f
            } catch (e: Exception) {
                importState = null; importPct = -1
                toast("Import failed: " + e.message)
                return@Thread
            }
            try {
                val rec = modelStore.importModel(
                    tmp,
                    filename = uri.lastPathSegment ?: "model.gguf",
                    onProgress = { phase, pct ->
                        importState = phase
                        importPct = pct
                    },
                    onYield = { workGate.maybeThrottle() }
                )
                tmp.delete()
                ui {
                    // auto-activate a freshly imported model (user can re-pick later)
                    if (activeModelId == null || modelStore.get(activeModelId ?: "") == null) {
                        activeModelId = rec.modelId
                        ModelStore.saveActiveModelId(File(filesDir, "models"), rec.modelId)
                    }
                }
                toast("Imported ${rec.modelId} (${rec.architecture})")
            } catch (e: Exception) {
                tmp.delete()
                toast("Import failed: " + e.message)
            } finally {
                importState = null
                importPct = -1
                workGate.end()
            }
        }.start()
    }

    private fun setActiveModel(id: String?): Boolean {
        val ok = id == null || modelStore.get(id) != null
        if (!ok) return false
        activeModelId = id
        ModelStore.saveActiveModelId(File(filesDir, "models"), id)
        toast(if (id == null) "No active model (envelope uses fallback binding)" else "Active model: $id")
        return true
    }

    // -- works --------------------------------------------------------------------------

    private val workImportGate = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun addFilesToWork(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (!workImportGate.compareAndSet(false, true)) {
            toast("A Work import is already running. Finish it before selecting more files.")
            return
        }
        // Snapshot which Work the picker targeted. A user may switch Works
        // before the import thread begins; never silently redirect the files.
        val selectedWork = activeWork
        // Copy selected SAF streams on a worker; large manuals must not
        // block the Activity/UI thread or create an extra cache copy.
        Thread({
            var added = 0
            var failed = 0
            var failureReason: String? = null
            try {
                val workId = selectedWork ?: worksStore.createWork(
                    "Work " + (worksStore.works().size + 1)
                ).also {
                    if (activeWork == null) {
                        activeWork = it
                        saveActiveWork(it)
                    }
                }
                for (uri in uris) {
                    try {
                        val name = contentResolver.query(
                            uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                            null, null, null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }?.takeIf { it.isNotBlank() }
                            ?: uri.lastPathSegment?.substringAfterLast('/')
                            ?: "document"
                        val input = contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("document stream unavailable")
                        input.use { worksStore.addStreamFile(workId, it, name) }
                        added++
                    } catch (e: Exception) {
                        failed++
                        if (failureReason == null) {
                            failureReason = if (e.message?.contains("insufficient free storage") == true)
                                "Device storage is nearly full"
                            else "a document could not be read or copied"
                        }
                    }
                }
            } catch (_: Exception) {
                failed += (uris.size - added)
                if (failureReason == null) failureReason = "Could not prepare the Work folder"
            } finally {
                workImportGate.set(false)
                val reason = failureReason ?: "unknown reason"
                val result = "Work import: $added added" +
                    (if (failed > 0) ", $failed failed ($reason)" else "")
                ui {
                    Toast.makeText(this, result, Toast.LENGTH_LONG).show()
                    if (::webView.isInitialized) {
                        webView.evaluateJavascript("refreshWorks();", null)
                    }
                }
            }
        }, "lola-work-bulk-import").start()
    }

    // -- work folders (reference + on-demand read; NO copy) ---------------------------

    /** Persist a SAF folder reference in the work. Files inside stay where
     *  they are; the app lists/reads them on demand (the LLM/agent decides
     *  what to read). */
    // Bounded, on-device folder OCR. Files remain in their original SAF tree.
    private val folderOcrRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var folderOcrStatus = "idle"
    @Volatile private var folderOcrCompleted = 0
    @Volatile private var folderOcrTotal = 0

    private fun startFolderOcr(workId: String, folderUri: Uri) {
        if (!folderOcrRunning.compareAndSet(false, true)) {
            toast("Folder OCR already running")
            return
        }
        folderOcrCompleted = 0
        folderOcrTotal = 0
        folderOcrStatus = "Scanning folder"
        Thread({
            try {
                val root = DocumentFile.fromTreeUri(this, folderUri)
                    ?: error("Folder no longer accessible")
                val queue = java.util.ArrayDeque<DocumentFile>()
                queue.add(root)
                val pdfs = mutableListOf<DocumentFile>()
                var visited = 0
                while (queue.isNotEmpty() && visited < 1000 && pdfs.size < 100) {
                    val node = queue.removeFirst()
                    visited++
                    if (node.isDirectory) {
                        node.listFiles().take(500).forEach { queue.add(it) }
                    } else if (node.isFile && node.name?.endsWith(".pdf", true) == true) {
                        pdfs.add(node)
                    }
                }
                folderOcrTotal = pdfs.size
                val cache = File(filesDir, "work-ocr/" + workId).apply { mkdirs() }
                var failedPdfs = 0
                pdfs.forEachIndexed { index, pdf ->
                    val key = java.security.MessageDigest.getInstance("SHA-256")
                        .digest((pdf.uri.toString() + ":" + pdf.length() + ":" + pdf.lastModified()).toByteArray())
                        .joinToString("") { "%02x".format(it) }
                    val output = File(cache, key + ".txt")
                    if (!output.isFile) {
                        try {
                            val fd = contentResolver.openFileDescriptor(pdf.uri, "r")
                                ?: error("PDF unreadable")
                            val pageCount = fd.use {
                                android.graphics.pdf.PdfRenderer(it).use { renderer -> renderer.pageCount }
                            }
                            // Persist each completed page independently; a restart only
                            // reprocesses missing pages, never silently skips the tail.
                            val pageDir = File(cache, key + ".pages").apply { mkdirs() }
                            for (page in 1..pageCount) {
                                val saved = File(pageDir, page.toString() + ".txt")
                                if (!saved.isFile) {
                                    val result = OfflinePdfOcr.scan(this@MainActivity, pdf.uri, page)
                                    val pending = File(pageDir, page.toString() + ".part")
                                    pending.writeText(result)
                                    if (!pending.renameTo(saved)) {
                                        pending.delete()
                                        error("Cannot commit OCR page " + page)
                                    }
                                }
                                folderOcrStatus = "OCR " + (pdf.name ?: "PDF") + " page " + page + "/" + pageCount
                            }
                            val tmp = File(cache, key + ".part")
                            tmp.bufferedWriter().use { writer ->
                                writer.append("SOURCE: ").append(pdf.uri.toString()).append('\n')
                                for (page in 1..pageCount) {
                                    val saved = File(pageDir, page.toString() + ".txt")
                                    if (!saved.isFile) error("Missing OCR page " + page)
                                    writer.append("PAGE ").append(page.toString()).append('\n')
                                    saved.forEachLine { line -> writer.append(line).append('\n') }
                                }
                            }
                            if (!tmp.renameTo(output)) {
                                tmp.delete()
                                error("Unable to commit OCR result")
                            }
                        } catch (e: Exception) {
                            File(cache, key + ".part").delete()
                            failedPdfs++
                            folderOcrStatus = "OCR error: " + (pdf.name ?: "PDF") + " — " + (e.message ?: "unknown")
                        }
                    }
                    folderOcrCompleted = index + 1
                    if (!folderOcrStatus.startsWith("OCR error")) {
                        folderOcrStatus = "Processed " + folderOcrCompleted + "/" + folderOcrTotal + " PDF files"
                    }
                }
                workIndexBridge.rebuild(workId)
                if (pdfs.isEmpty()) folderOcrStatus = "No PDFs found in bounded folder scan"
                else folderOcrStatus = "Finished: " + (folderOcrCompleted - failedPdfs) + "/" + folderOcrTotal + " cached; " + failedPdfs + " failed (all PDF pages attempted)"
            } catch (e: Exception) {
                folderOcrStatus = "Failed: " + (e.message ?: "folder inaccessible")
            } finally {
                folderOcrRunning.set(false)
            }
        }, "lola-folder-ocr").start()
    }

    private fun importFolderToWork(uri: Uri) {
        val workId = activeWork ?: worksStore.createWork("Work ${worksStore.works().size + 1}")
        if (activeWork != workId) { activeWork = workId; saveActiveWork(workId) }
        try {
            // CRITICAL: OpenDocumentTree does not persist access by itself —
            // without this the saved reference stops working after the picker
            // closes / the app is backgrounded.
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
                .onFailure { runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            val name = DocumentFile.fromTreeUri(this, uri)?.name ?: "folder"
            val root = DocumentFile.fromTreeUri(this, uri)
            if (root == null || !root.canRead()) {
                toast("Cannot read selected folder. Choose a folder in Android Files and grant access.")
                return
            }
            // A SAF tree URI is the folder identity, not its display name.
            if (worksStore.folders(workId).any { it.uri == uri.toString() }) {
                toast("Folder already imported in this Work — no duplicate added")
                return
            }
            worksStore.addFolder(workId, name, uri.toString())
            startFolderOcr(workId, uri)
            val canRead = runCatching { root.listFiles().isNotEmpty() }.getOrNull()
            toast(when (canRead) {
                true -> "Folder \"$name\" added — files accessible"
                false -> "Folder \"$name\" added — folder is empty or files are not visible"
                null -> "Folder \"$name\" added — unable to verify contents"
            })
        } catch (e: Exception) {
            toast("Folder import failed: " + e.message)
        }
    }

    private fun releaseFolderUri(workId: String, folderId: String) {
        runCatching {
            val wf = worksStore.folders(workId).firstOrNull { it.folderId == folderId } ?: return@runCatching
            contentResolver.releasePersistableUriPermission(Uri.parse(wf.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun workFolders(): List<WorkFolder> {
        val wid = currentRequestWorkId() ?: return emptyList()
        return worksStore.folders(wid)
    }

    private fun docRoot(wf: WorkFolder): FolderRef.Resolver? =
        DocumentFile.fromTreeUri(this, Uri.parse(wf.uri))?.let { DocResolver(this, it) }

    /** Recursively list files in a folder reference (pure core: depth/entry
     *  caps, traversal-safe). */
    private fun listFolderRef(wf: WorkFolder): List<FolderRef.FileNode> =
        docRoot(wf)?.let { FolderRef.list(it) } ?: emptyList()

    private fun folderSummary(fid: String): String {
        val wf = workFolders().firstOrNull { it.folderId == fid }
            ?: return "E1 observed: ${fid.ifBlank { "no" }} folder(s) — " +
                workFolders().joinToString(", ") { "\"${it.folderId}\": \"${it.name}\" (pick one for read_folder_file)" }
        val files = listFolderRef(wf)
        val lines = files.take(120).joinToString("; ") { (p, len) -> "$p (${len}B)" }
        return "E1 observed: folder \"${wf.name}\" ($fid) contains ${files.size} file(s): " +
            (lines.ifEmpty { "(empty or unreadable)" } + if (files.size > 120) " …truncated" else "")
    }

    private fun readFolderFileRef(fid: String, name: String): String {
        val wf = workFolders().firstOrNull { it.folderId == fid }
            ?: throw AgentTools.AgentToolsError("folder not found: $fid")
        val root = docRoot(wf) ?: throw AgentTools.AgentToolsError("cannot open folder")
        val node = try {
            FolderRef.resolve(root, name)
        } catch (e: FolderRef.RefError) {
            throw AgentTools.AgentToolsError(e.message ?: "bad path")
        }
        val u = node.uri ?: throw AgentTools.AgentToolsError("no uri for file")
        val preview = contentResolver.openInputStream(Uri.parse(u))?.use {
            BoundedTextPreview.read(it)
        } ?: throw AgentTools.AgentToolsError("cannot read file")
        val size = node.sizeBytes().takeIf { it >= 0 }?.toString() ?: "unknown"
        return "E2 cited-local: \"${wf.name}/${name.trim()}\" ($size bytes" +
            (if (preview.truncated) ", preview truncated" else "") + "): " + preview.text
    }

    // -- chat (multi-session + agent) ------------------------------------------------------------

    // New sessions are created inside ChatRunner under its shared process lock.

    // -- voice chat (on-device STT; transcript is sent as a normal message) ---

    private val speechRecognizer: SpeechRecognizer? by lazy {
        if (SpeechRecognizer.isRecognitionAvailable(this))
            SpeechRecognizer.createSpeechRecognizer(this) else null
    }
    private var voiceListening = false

    private fun beginVoiceListening() {
        if (voiceListening) return
        val sr = speechRecognizer ?: run {
            toast("Voice input unavailable on this device")
            return
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { ui { toast("Voice input ended") } }
            override fun onError(error: Int) {
                voiceListening = false
                ui { toast("Voice error (code $error)") }
            }
            override fun onResults(results: Bundle?) {
                voiceListening = false
                val text = results
                    ?.getStringArrayList(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.trim()
                    ?: ""
                if (text.isNotEmpty()) runChat(text, false)
                else ui { toast("No speech detected") }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        voiceListening = true
        ui { toast("Listening… speak now") }
        sr.startListening(intent)
    }

    private fun workContext(): String {
        val id = currentRequestWorkId()
        val w = worksStore.works().firstOrNull { it["id"] == id } ?: return "no active work"
        val files = (w["files"] as List<WorkFile>).joinToString(", ") { it.filename }
        return "work \"${w["name"]}\" with files: ${files.ifEmpty { "(none)" }}"
    }

    private fun runChat(text: String, useAgent: Boolean, allowFileContentEgress: Boolean = false,
        allowLegacyHistoryEgress: Boolean = false, expectedProvider: Provider? = null) {
        val msg = text.trim()
        if (msg.isEmpty()) return
        // Atomic admission: two JS/voice callbacks cannot enter simultaneously.
        if (!chatDispatchGate.compareAndSet(false, true)) return
        // Capture both at dispatch, before the worker or overlay can queue.
        val selectedSession = activeSession
        val selectedWork = activeWork
        chatPending = true
        chatError = null
        lastChat = System.currentTimeMillis()
        Thread {
            requestWork.set(RequestWork(selectedWork))
            try {
                val runner = chatRunner
                runner.activeSession = selectedSession
                runner.run(msg, useAgent, selectedSession, selectedWork,
                    allowFileContentEgress, allowLegacyHistoryEgress, expectedProvider)
                // Newly created session becomes selected only if the UI has
                // not moved elsewhere since the request was dispatched.
                if (activeSession == selectedSession) activeSession = runner.activeSession
                chatError = runner.lastError
            } catch (e: Exception) {
                // Never return provider/agent exception payloads to the UI.
                chatError = "chat failed (${e.javaClass.simpleName})"
            } finally {
                requestWork.remove()
                chatPending = false
                chatDispatchGate.set(false)
            }
        }.start()
    }

    /** Deterministic local tool observations for the agent (evidence-labeled). */
    private fun agentTools(): AgentTools {
        fun modelsSummary(): String {
            val ms = modelStore.listModels()
            if (ms.isEmpty()) return "E1 observed: no model weights stored; no native inference engine. GGUF not required for provider-based AI."
            return "E1 observed (stored model metadata only; no native inference engine): " + ms.joinToString("; ") {
                "${it.modelId} (${it.architecture}, ${it.totalParams ?: "?"} params)${if (it.modelId == activeModelId) " [ACTIVE]" else ""}"
            }
        }
        fun worksSummary(): String {
            val ws = worksStore.works()
            if (ws.isEmpty()) return "E1 observed: 0 works (file workspaces)"
            return "E1 observed: " + ws.joinToString("; ") {
                "\"${it["name"]}\" (${(it["files"] as List<WorkFile>).size} files)${if (it["id"] == activeWork) " [ACTIVE]" else ""}"
            }
        }
        fun sessionsSummary(): String {
            val ss = chatSessions.list()
            if (ss.isEmpty()) return "E1 observed: 0 chat sessions"
            return "E1 observed: " + ss.take(10).joinToString("; ") {
                "\"${it.title}\" (${chatSessions.load(it.id).size} msgs)${if (it.id == activeSession) " [ACTIVE]" else ""}"
            }
        }
        return AgentTools(
            models = { modelsSummary() },
            works = { worksSummary() },
            sessions = { sessionsSummary() },
            status = {
                val env = Envelope.build(
                    runtime = Envelope.RUNTIME_ANDROID,
                    models = modelStore.listModels().associate { it.modelId to it.totalParams },
                    hasNetwork = isNetworkAvailable(),
                    humanAvailable = true,
                    activeModelId = activeModelId,
                    nativeInferenceReady = false,
                    remoteProviderConfigured = isRemoteProviderConfiguredForActiveChat()
                )
                val prov = ProviderRoutingPolicy.resolve(
                    providerStore.list(),
                    activeSession?.let { chatSessions.get(it)?.providerId }
                )
                "E1 observed: protocol levels ${env.reachableLevels.joinToString(",")}; " +
                    "native_inference=false; remote_attempt=${env.remoteAttemptReady} (endpoint unverified); " +
                    "stored_model=${activeModelId ?: "none"}; provider=${prov?.let { "\"${it.name}\"(" + it.model + ")" } ?: "none"}; " +
                    "session=${activeSession ?: "none"}; work=${currentRequestWorkId() ?: "none"}"
            },
            readFile = { fileId ->
                val wid = currentRequestWorkId() ?: throw AgentTools.AgentToolsError("no active work")
                val f = worksStore.files(wid).firstOrNull { it.fileId == fileId }
                    ?: throw AgentTools.AgentToolsError("file not found in active work")
                val file = File(f.path).takeIf { it.isFile }
                    ?: throw AgentTools.AgentToolsError("attached work file missing")
                val preview = file.inputStream().use { BoundedTextPreview.read(it) }
                "E2 cited-local: ${f.filename} (${f.sizeBytes} bytes" +
                    (if (preview.truncated) ", preview truncated" else "") + "): " + preview.text
            },
            listFolder = { fid -> folderSummary(fid) },
            readFolderFile = { fid, name -> readFolderFileRef(fid, name) }
        )
    }

    // -- network ------------------------------------------------------------------------------

    /** A chat bound to a disabled/removed provider has NO permitted remote
     *  route even if another provider is globally enabled. */
    private fun isRemoteProviderConfiguredForActiveChat(): Boolean =
        ProviderRoutingPolicy.resolve(
            providerStore.list(),
            activeSession?.let { chatSessions.get(it)?.providerId }
        ) != null

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // -- bridge consumed by the WebView UI -------------------------------------------------------
    //
    // Contract: methods that return a value are synchronous (pure file I/O or
    // thread-safe shared prefs). UI-thread-only side effects go through [ui].

    inner class Bridge {

        @android.webkit.JavascriptInterface
        fun hasNetwork(): Boolean = isNetworkAvailable()

        @android.webkit.JavascriptInterface
        fun modelsJson(): String {
            val arr = JSONArray()
            for (m in modelStore.listModels()) {
                arr.put(JSONObject().apply {
                    put("id", m.modelId); put("filename", m.filename)
                    put("sha256", m.sha256); put("version", m.version)
                    put("architecture", m.architecture); put("basename", m.basename)
                    put("tensor_count", m.tensorCount)
                    put("total_params", m.totalParams ?: JSONObject.NULL)
                    put("context_length", m.contextLength ?: JSONObject.NULL)
                    put("size_bytes", m.sizeBytes)
                    put("active", m.modelId == activeModelId)
                    put("issues", JSONArray(m.issues))
                })
            }
            return JSONObject().put("models", arr)
                .put("active_model", activeModelId ?: JSONObject.NULL)
                .toString()
        }

        @android.webkit.JavascriptInterface
        fun envelopeJson(): String =
            JSONObject(
                Envelope.build(
                    runtime = Envelope.RUNTIME_ANDROID,
                    models = modelStore.listModels().associate { it.modelId to it.totalParams },
                    hasNetwork = isNetworkAvailable(),
                    humanAvailable = true,
                    activeModelId = activeModelId,
                    nativeInferenceReady = false,
                    remoteProviderConfigured = isRemoteProviderConfiguredForActiveChat()
                ).toJson()
            ).put("scope", "selected_main_chat").toString()

        @android.webkit.JavascriptInterface
        fun prefsJson(): String = prefs.toJson()

        @android.webkit.JavascriptInterface
        fun applyPrefs(json: String): Boolean {
            return try {
                prefs = Preferences.fromJson(json)   // pure
                savePrefs()                           // thread-safe
                ui { applyFontSize() }                 // WebView must be UI-thread
                true
            } catch (e: Exception) {
                toast("Settings rejected: " + e.message)
                false
            }
        }

        @android.webkit.JavascriptInterface
        fun speak(text: String) { ttsSpeak(text) }

        @android.webkit.JavascriptInterface
        fun pickGguf() = ui {
            if (importState != null) { toast("Import already in progress"); return@ui }
            pickGguf.launch(arrayOf("application/octet-stream", "application/gzip", "*/*"))
        }

        @android.webkit.JavascriptInterface
        fun removeModel(id: String): Boolean {
            val ok = runCatching { modelStore.remove(id) }.getOrDefault(false)
            if (ok) {
                val cur = activeModelId
                if (cur == id) {
                    activeModelId = null
                    ModelStore.saveActiveModelId(File(filesDir, "models"), null)
                }
            }
            return ok
        }

        @android.webkit.JavascriptInterface
        fun activateModel(id: String): Boolean = setActiveModel(id)

        /** Bundled in-repo model metadata (for the UI card). */
        @android.webkit.JavascriptInterface
        fun bundledModelJson(): String {
            val arr = JSONArray()
            BUNDLED_MODELS.forEach { b ->
                val imported = modelStore.get(b.id) != null
                arr.put(JSONObject()
                    .put("id", b.id).put("name", b.name).put("repo", b.repo)
                    .put("path", b.path).put("size_bytes", b.sizeBytes)
                    .put("sha256", b.sha256).put("imported", imported))
            }
            return JSONObject().put("models", arr).toString()
        }

        /** Download the bundled model from GitHub LFS (no token needed) and
         *  import it. sha256-verified against the committed digest. */
        @android.webkit.JavascriptInterface
        fun bundledModelDownload(id: String) {
            val b = BUNDLED_MODELS.firstOrNull { it.id == id }
            if (b == null) { toast("Unknown bundled model: $id"); return }
            if (modelStore.get(b.id) != null) {
                // already present — just activate it
                ui { setActiveModel(b.id) }
                toast("Already imported — set as active")
                return
            }
            if (bundledState != null) { toast("Already downloading"); return }
            if (!workGate.begin("bundled-download", 0)) {
                toast("Busy — wait for the current process, then retry"); return
            }
            bundledState = "resolving"; bundledPct = -1
            Thread {
                val tmp = File(cacheDir, "bundled_" + b.id + ".gguf")
                val sha = java.security.MessageDigest.getInstance("SHA-256")
                var lastErr: String? = null
                var ok = false
                for (branch in BUNDLED_BRANCHES) {
                    val url = "https://media.githubusercontent.com/media/${b.repo}/${branch}/${b.path}"
                    var conn: java.net.HttpURLConnection? = null
                    try {
                        val c = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 20_000
                            readTimeout = 60_000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "lola-aigentic")
                        }
                        conn = c
                        val code = c.responseCode
                        if (code == 404) { c.disconnect(); lastErr = "not on branch $branch"; continue }
                        if (code !in 200..299) {
                            val e = c.errorStream?.bufferedReader()?.readText()?.take(160) ?: ""
                            c.disconnect(); lastErr = "HTTP $code on $branch — $e"; continue
                        }
                        val len = c.contentLength.toLong()
                        bundledState = "downloading"
                        c.inputStream.use { input ->
                            tmp.outputStream().use { out ->
                                val buf = ByteArray(1024 * 512)
                                var got = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    sha.update(buf, 0, n)
                                    got += n
                                    bundledBytes = got
                                    bundledPct = if (len > 0) (got * 100 / len).toInt() else -1
                                }
                            }
                        }
                        c.disconnect()
                        val digest = sha.digest().joinToString("") { "%02x".format(it) }
                        if (digest != b.sha256) {
                            tmp.delete()
                            lastErr = "sha256 mismatch (got $digest) — refusing to import"
                            continue
                        }
                        ok = true
                        break
                    } catch (e: Exception) {
                        lastErr = e.message
                        try { conn?.disconnect() } catch (_: Exception) {}
                    }
                }
                if (!ok) {
                    bundledState = null; bundledPct = -1; workGate.end()
                    toast("Bundled download failed: " + (lastErr ?: "unknown") + " — you can also download from HuggingFace below")
                    return@Thread
                }
                try {
                    val rec = modelStore.importModel(
                        tmp, modelId = b.id, filename = b.path.substringAfterLast('/'),
                        onProgress = { phase, pct -> bundledState = phase; bundledPct = pct },
                        onYield = { workGate.maybeThrottle() }
                    )
                    tmp.delete()
                    ui {
                        activeModelId = rec.modelId
                        ModelStore.saveActiveModelId(File(filesDir, "models"), rec.modelId)
                    }
                    toast("Bundled model imported + set active: " + rec.modelId)
                } catch (e: Exception) {
                    tmp.delete()
                    toast("Bundled import failed: " + e.message)
                } finally {
                    bundledState = null; bundledPct = -1; workGate.end()
                }
            }.start()
        }

        @android.webkit.JavascriptInterface
        fun bundledDownloadState(): String = JSONObject()
            .put("state", bundledState ?: "idle")
            .put("pct", bundledPct)
            .put("bytes", bundledBytes)
            .toString()

        /** Recommended GGUF catalog (curated for phones). */
        @android.webkit.JavascriptInterface
        fun hfRecommendedJson(): String {
            val arr = JSONArray()
            RECOMMENDED_MODELS.forEach { r ->
                arr.put(JSONObject()
                    .put("id", r.id).put("name", r.name).put("repo", r.repo)
                    .put("file", r.file).put("approx_bytes", r.approxBytes)
                    .put("note", r.note))
            }
            val hasTok = hfToken().isNotBlank()
            return JSONObject().put("models", arr).put("has_token", hasTok).toString()
        }

        /** Download a recommended model from HuggingFace (authenticated
         *  when an huggingface provider with a token exists). */
        @android.webkit.JavascriptInterface
        fun hfDownload(recId: String) {
            val rec = RECOMMENDED_MODELS.firstOrNull { it.id == recId }
            if (rec == null) { toast("Unknown recommended model: $recId"); return }
            ui { startHfDownload(rec) }
        }

        /** Polled by the UI: HF download progress. */
        @android.webkit.JavascriptInterface
        fun hfDownloadState(): String {
            return JSONObject()
                .put("state", hfDownloadState ?: "idle")
                .put("pct", hfDownloadPct)
                .put("total", hfDownloadTotal)
                .put("bytes", hfDownloadBytes)
                .toString()
        }

        /** Polled by the UI: current session log + import/chat pending state. */
        @android.webkit.JavascriptInterface
        fun chatState(): String {
            val sid = activeSession
            val arr = JSONArray()
            if (sid != null) chatSessions.load(sid).takeLast(80).forEach {
                arr.put(JSONObject().put("role", it.role).put("content", it.content))
            }
            return JSONObject()
                .put("messages", arr)
                .put("active_session", sid ?: JSONObject.NULL)
                .put("active_work", activeWork ?: JSONObject.NULL)
                .put("import_state", importState ?: "idle")
                .put("import_pct", importPct)
                .put("chat_pending", chatPending)
                .put("chat_error", chatError ?: JSONObject.NULL)
                .toString()
        }

        // -- works ---------------------------------------------------------------

        /** Active work's file/folder manifest as JSON (for the + attach menu). */
        @android.webkit.JavascriptInterface
        fun workFilesJson(): String {
            val o = JSONObject()
            val w = worksStore.works().firstOrNull { it["id"] == activeWork }
            o.put("active_work", w?.get("id") ?: JSONObject.NULL)
            o.put("name", w?.get("name") ?: JSONObject.NULL)
            val fa = JSONArray()
            (w?.get("files") as? List<WorkFile>)?.forEach { f ->
                fa.put(JSONObject().put("filename", f.filename).put("file_id", f.fileId)
                    .put("size_bytes", f.sizeBytes))
            }
            val fo = JSONArray()
            (w?.get("folders") as? List<WorkFolder>)?.forEach { f ->
                fo.put(JSONObject().put("name", f.name).put("folder_id", f.folderId))
            }
            o.put("files", fa).put("folders", fo)
            return o.toString()
        }

        /** New chat session bound to a work (Work chat). */
        @android.webkit.JavascriptInterface
        fun workChat(workId: String): String = ChatRunner.mutateIfIdle("") {
            if (chatDispatchGate.get()) return@mutateIfIdle ""
            val w = worksStore.works().firstOrNull { it["id"] == workId }
                ?: return@mutateIfIdle ""
            activeWork = workId
            saveActiveWork(workId)
            val sid = chatSessions.create("Work chat · ${w["name"]}", workId)
            activeSession = sid
            sid
        }

        // -- AI assistant panel (separate session + provider binding) ------------
        private val assistantSessions = ChatSessions(File(filesDir, "assistant"))
        private val assistantProviders = ProviderStore(File(filesDir, "providers"))
        @Volatile private var assistantSession: String? = null
        @Volatile private var assistantPending = false
        @Volatile private var assistantError: String? = null
        private val assistantGate = java.util.concurrent.atomic.AtomicBoolean(false)
        private val assistantRunner: ChatRunner by lazy {
            ChatRunner(
                store = assistantProviders,
                sessions = assistantSessions,
                client = chatClient,
                agentFactory = { chatAgent },
                template = { prefs.template },
                workContext = { "assistant panel" },
                statusLine = { "" },
            )
        }

        @Synchronized private fun assistantEnsure(): String {
            assistantSession?.let { if (assistantSessions.get(it) != null) return it }
            val sid = assistantSessions.create("AI assistant", null)
            assistantSession = sid
            return sid
        }

        @android.webkit.JavascriptInterface
        fun assistantState(): String {
            val sid = assistantSession
            val arr = JSONArray()
            if (sid != null) assistantSessions.load(sid).takeLast(60).forEach {
                arr.put(JSONObject().put("role", it.role).put("content", it.content))
            }
            val prov = if (sid != null) assistantSessions.get(sid)?.providerId else null
            return JSONObject()
                .put("messages", arr)
                .put("pending", assistantPending)
                .put("error", assistantError ?: JSONObject.NULL)
                .put("provider", prov ?: JSONObject.NULL)
                .toString()
        }

        @android.webkit.JavascriptInterface
        fun assistantChat(text: String) {
            val msg = text.trim()
            if (msg.isEmpty() || !assistantGate.compareAndSet(false, true)) return
            assistantPending = true
            assistantError = null
            Thread {
                try {
                    val sid = assistantEnsure()
                    val runner = assistantRunner
                    runner.activeSession = sid
                    // One shared pipeline captures history BEFORE appending the
                    // current user message; no duplicated prompt.
                    runner.run(msg, false)
                    assistantError = runner.lastError
                } catch (e: Exception) {
                    assistantError = "assistant failed (${e.javaClass.simpleName})"
                } finally {
                    assistantPending = false
                    assistantGate.set(false)
                }
            }.start()
        }

        @android.webkit.JavascriptInterface
        fun assistantBindProvider(pid: String) {
            ChatRunner.mutateIfIdle(Unit) {
                if (assistantGate.get()) return@mutateIfIdle
                val sid = assistantEnsure()
                val id = pid.ifBlank { null }?.takeIf { assistantProviders.get(it) != null }
                assistantSessions.bindProvider(sid, id)
                // Provider binding must not silently enable a cloud provider.
            }
        }

        @android.webkit.JavascriptInterface
        fun assistantClear() {
            ChatRunner.mutateIfIdle(Unit) {
                if (assistantGate.get()) return@mutateIfIdle
                assistantSession?.let { assistantSessions.delete(it) }
                assistantSession = null
                assistantPending = false
            }
        }

        @android.webkit.JavascriptInterface
        fun worksJson(): String {
            val arr = JSONArray()
            for (w in worksStore.works()) {
                val f = w["files"] as List<WorkFile>
                val fa = JSONArray()
                f.forEach { fa.put(JSONObject().put("file_id", it.fileId).put("filename", it.filename)
                    .put("size_bytes", it.sizeBytes)) }
                val fold = (w["folders"] as List<WorkFolder>)
                val faf = JSONArray()
                fold.forEach { faf.put(JSONObject().put("folder_id", it.folderId).put("name", it.name)) }
                arr.put(JSONObject().put("id", w["id"]).put("name", w["name"])
                    .put("files", fa).put("folders", faf).put("active", w["id"] == activeWork))
            }
            return JSONObject().put("works", arr)
                .put("active_work", activeWork ?: JSONObject.NULL).toString()
        }

        @android.webkit.JavascriptInterface
        fun createWork(name: String): String {
            val id: String = worksStore.createWork(name)
            activeWork = id
            saveActiveWork(id)
            return id
        }

        @android.webkit.JavascriptInterface
        fun setActiveWork(id: String) {
            if (worksStore.works().any { (it["id"] as String) == id }) {
                activeWork = id
                saveActiveWork(id)
            }
        }

        @android.webkit.JavascriptInterface
        fun removeWork(id: String): Boolean = ChatRunner.mutateIfIdle(false) {
            // Delete only when no chat reads Work files and no SAF import is
            // writing a document into this directory.
            if (workImportGate.get()) return@mutateIfIdle false
            val ok = worksStore.removeWork(id)
            if (ok && activeWork == id) {
                activeWork = worksStore.works().firstOrNull()?.let { it["id"] as String }
                saveActiveWork(activeWork)
            }
            ok
        }

        @android.webkit.JavascriptInterface
        fun pickWorkFiles() = ui { pickWorkFiles.launch(arrayOf("*/*")) }

        @android.webkit.JavascriptInterface
        fun pickWorkFolder() = ui { pickWorkFolder.launch(null) }

        /** Offline inventory of a SAF folder reference; metadata only, never pretend it is OCR. */
        /** Capability report: imported GGUF is not equivalent to an executable local model. */
        @android.webkit.JavascriptInterface
        fun pickOfflinePdfOcr() = ui { pickOfflinePdf.launch(arrayOf("application/pdf")) }

        @android.webkit.JavascriptInterface
        fun offlineOcrResultJson(): String = JSONObject()
            .put("busy", offlineOcrBusy)
            .put("text", offlineOcrResult)
            .put("page", 1)
            .toString()

        @android.webkit.JavascriptInterface
        fun offlineCapabilityJson(): String = JSONObject()
            .put("gguf_import", modelStore.listModels().isNotEmpty())
            .put("active_model", activeModelId ?: JSONObject.NULL)
            .put("native_inference", false)
            .put("offline_chat", false)
            .put("offline_deterministic_tools", true)
            .put("offline_generative_ai", false)
            .put("remote_provider_configured", isRemoteProviderConfiguredForActiveChat())
            .put("pdf_text_extraction", false)
            .put("pdf_ocr", "single_page_latin_ocr_available")
            .put("offline_document_search", false)
            .put("next_step", "Use an explicitly enabled compatible AI provider for generative chat; expand optional on-device OCR/search independently of GGUF")
            .toString()

        /** Local-only lexical search over completed OCR cache files.
         *  Does not invoke providers, upload document text, or read partial files.
         */
        @android.webkit.JavascriptInterface
        fun searchWorkOcr(query: String): String {
            val wid = activeWork ?: return JSONObject().put("error", "No active Work").toString()
            val words = query.lowercase(java.util.Locale.ROOT)
                .split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.length >= 2 }.distinct().take(8)
            if (words.isEmpty()) return JSONObject().put("error", "Enter a search term").toString()
            val root = File(filesDir, "work-ocr/" + wid)
            val matches = JSONArray()
            var inspected = 0
            root.listFiles()?.filter { it.isFile && it.name.matches(Regex("[0-9a-f]{64}\\.txt")) }
                ?.take(100)?.forEach { file ->
                    inspected++
                    // Stream large manuals rather than excluding files over 2 MB.
                    // Bound scanned lines and results to avoid unbounded work.
                    runCatching {
                        file.bufferedReader().use { reader ->
                            val source = reader.readLine()?.removePrefix("SOURCE: ") ?: ""
                            var page = 0
                            var linesRead = 0
                            while (linesRead++ < 250_000 && matches.length() < 30) {
                                val line = reader.readLine() ?: break
                                if (line.startsWith("PAGE ")) {
                                    page = line.removePrefix("PAGE ").toIntOrNull() ?: page
                                }
                                val normalized = line.lowercase(java.util.Locale.ROOT)
                                if (words.all { normalized.contains(it) }) {
                                    matches.put(JSONObject()
                                        .put("source", source)
                                        .put("page", page)
                                        .put("excerpt", line.take(280)))
                                }
                            }
                        }
                    }
                    if (matches.length() >= 30) return@forEach
                }
            return JSONObject().put("matches", matches).put("inspected", inspected)
                .put("local_only", true).toString()
        }

        /** Resume a previously imported folder. Completed per-file OCR caches are reused. */
        @android.webkit.JavascriptInterface
        fun resumeFolderOcr(folderId: String): String {
            val wid = activeWork ?: return "No active Work"
            val folder = worksStore.folders(wid).firstOrNull { it.folderId == folderId }
                ?: return "Folder reference not found"
            if (folderOcrRunning.get()) return "Folder OCR already running"
            val uri = Uri.parse(folder.uri)
            val readable = runCatching {
                DocumentFile.fromTreeUri(this@MainActivity, uri)?.canRead() == true
            }.getOrDefault(false)
            if (!readable) return "Folder access expired; reselect the folder in Android Files"
            startFolderOcr(wid, uri)
            return "OCR scan started; previously completed PDF caches will be reused"
        }

        @android.webkit.JavascriptInterface
        fun workIndexStatusJson(): String {
            val id = activeWork ?: return JSONObject().put("phase", "NO_WORK").toString()
            val state = workIndexBridge.state(id)
            return JSONObject().put("phase", state.phase).put("files", state.files).put("pages", state.pages).toString()
        }

        @android.webkit.JavascriptInterface
        fun rebuildWorkIndex(): String {
            val id = activeWork ?: return "No active Work"
            return if (workIndexBridge.rebuild(id)) "Indexing started" else "Index already running"
        }

        @android.webkit.JavascriptInterface
        fun folderOcrStatusJson(): String = JSONObject()
            .put("running", folderOcrRunning.get())
            .put("completed", folderOcrCompleted)
            .put("total", folderOcrTotal)
            .put("message", folderOcrStatus)
            .toString()

        @android.webkit.JavascriptInterface
        fun scanWorkFolder(fid: String): String {
            val wf = workFolders().firstOrNull { it.folderId == fid }
                ?: return JSONObject().put("error", "folder not found").toString()
            return try {
                val files = listFolderRef(wf)
                val arr = JSONArray()
                files.take(500).forEach { node ->
                    arr.put(JSONObject().put("path", node.path).put("size_bytes", node.sizeBytes))
                }
                JSONObject().put("folder", wf.name).put("total", files.size)
                    .put("listed", arr.length()).put("truncated", files.size > 500)
                    .put("files", arr).put("ocr_status", "not_available_in_android")
                    .toString()
            } catch (e: Exception) {
                JSONObject().put("error", e.message ?: "folder scan failed").toString()
            }
        }

        @android.webkit.JavascriptInterface
        fun removeWorkFolder(fid: String): Boolean = ChatRunner.mutateIfIdle(false) {
            if (workImportGate.get()) return@mutateIfIdle false
            val wid = activeWork ?: return@mutateIfIdle false
            val folder = worksStore.folders(wid).firstOrNull { it.folderId == fid }
                ?: return@mutateIfIdle false
            val removed = worksStore.removeFolder(wid, fid)
            if (removed) {
                // The folder is a SAF reference, not a local copy. A failed
                // permission release must not resurrect deleted metadata.
                runCatching {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(folder.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            removed
        }

        @android.webkit.JavascriptInterface
        fun removeWorkFile(fileId: String): Boolean = ChatRunner.mutateIfIdle(false) {
            if (workImportGate.get()) return@mutateIfIdle false
            val wid = activeWork ?: return@mutateIfIdle false
            runCatching { worksStore.removeFile(wid, fileId) }.getOrDefault(false)
        }

        // -- chat (multi-session) --------------------------------------------------

        /** Count legacy untagged messages before obtaining explicit one-turn permission. */
        @android.webkit.JavascriptInterface
        fun legacyHistoryStatsJson(): String = ChatRunner.mutateIfIdle("""{"count":0,"busy":true}""") {
            val id = activeSession
            val log = if (id == null) emptyList() else runCatching { chatSessions.load(id) }.getOrDefault(emptyList())
            JSONObject().put("count", log.count { it.role == "user" || it.role == "assistant" })
                .put("busy", false).toString()
        }

        /** Explicit, one-request permission to include historical untagged entries. */
        @android.webkit.JavascriptInterface
        fun sendChatWithLegacyHistoryConsent(text: String, useAgent: Boolean,
            allowFileContentEgress: Boolean, allowLegacyHistoryEgress: Boolean) {
            if (!allowLegacyHistoryEgress) {
                runChat(text, useAgent) // no file egress without native permission
                return
            }
            // WebView booleans are NOT consent. Native confirmation is mandatory,
            // and binds approval to the session selected when it was requested.
            val selectedSessionId = activeSession
            val selectedWorkId = activeWork
            val selectedProviderSnapshot = ProviderRoutingPolicy.resolve(providerStore.list(),
                selectedSessionId?.let { chatSessions.get(it)?.providerId })?.copy()
            if (selectedProviderSnapshot == null) return
            val legacyCount = selectedSessionId?.let { sid ->
                runCatching { chatSessions.load(sid).count {
                    it.role == "user" || it.role == "assistant"
                } }.getOrDefault(0)
            } ?: 0
            if (legacyCount <= 0) return
            ui {
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("Share older chat history once?")
                    .setMessage("This will send up to $legacyCount older, untagged messages " +
                        "from this chat to the enabled AI provider for ONE request. " +
                        "Older messages may include private offline prompts or document excerpts. " +
                        (if (useAgent && allowFileContentEgress)
                            "You are also approving local Work file excerpts in this request. "
                         else "") +
                        "Cancel keeps these messages local.")
                    .setNegativeButton("Keep local", null)
                    .setPositiveButton("Share once") { _, _ ->
                        val currentProviderSnapshot = ProviderRoutingPolicy.resolve(providerStore.list(),
                            selectedSessionId?.let { chatSessions.get(it)?.providerId })?.copy()
                        if (activeSession != selectedSessionId ||
                            (useAgent && allowFileContentEgress && activeWork != selectedWorkId) ||
                            currentProviderSnapshot != selectedProviderSnapshot) {
                            toast("Chat or provider changed. Review sharing permission again.")
                        } else {
                            runChat(text, useAgent, useAgent && allowFileContentEgress,
                                true, selectedProviderSnapshot)
                            if (::webView.isInitialized) webView.evaluateJavascript(
                                "document.getElementById('chatInput').value='';" +
                                    "document.getElementById('chatInput').style.height='auto';tickImport();",
                                null)
                        }
                    }
                    .show()
            }
        }


        @android.webkit.JavascriptInterface
        fun sendChat(text: String, useAgent: Boolean) { runChat(text, useAgent) }

        /** Explicit permission applies to this single agent request only. */
        @android.webkit.JavascriptInterface
        fun sendChatWithFileConsent(text: String, useAgent: Boolean, allowFileContentEgress: Boolean) {
            if (!useAgent || !allowFileContentEgress) {
                runChat(text, useAgent)
                return
            }
            val selectedSessionId = activeSession
            val selectedWorkId = activeWork
            val selectedProviderSnapshot = ProviderRoutingPolicy.resolve(providerStore.list(),
                selectedSessionId?.let { chatSessions.get(it)?.providerId })?.copy()
            if (selectedProviderSnapshot == null) return
            // A JavaScript boolean is not proof of user permission.
            ui {
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("Share Work file excerpts once?")
                    .setMessage("This request may send local tool observations to your AI " +
                        "provider, including Work filenames or document excerpts, active " +
                        "session identifiers, and provider or model status. " +
                        "Approval applies only to this request; later chats do not inherit it.")
                    .setNegativeButton("Keep local", null)
                    .setPositiveButton("Share once") { _, _ ->
                        val currentProviderSnapshot = ProviderRoutingPolicy.resolve(providerStore.list(),
                            selectedSessionId?.let { chatSessions.get(it)?.providerId })?.copy()
                        if (activeSession != selectedSessionId || activeWork != selectedWorkId ||
                            currentProviderSnapshot != selectedProviderSnapshot) {
                            toast("Chat, Work or provider changed. Review permission again.")
                        } else {
                            runChat(text, true, true,
                                expectedProvider = selectedProviderSnapshot)
                            if (::webView.isInitialized) webView.evaluateJavascript(
                                "document.getElementById('chatInput').value='';" +
                                    "document.getElementById('chatInput').style.height='auto';tickImport();",
                                null)
                        }
                    }.show()
            }
        }

        @android.webkit.JavascriptInterface
        fun newChat(title: String): String = ChatRunner.mutateIfIdle("") {
            if (chatDispatchGate.get()) return@mutateIfIdle ""
            val sid = chatSessions.create(title.ifBlank { "Chat " + (chatSessions.list().size + 1) }, activeWork)
            activeSession = sid
            sid
        }

        @android.webkit.JavascriptInterface
        fun openSession(id: String): Boolean = ChatRunner.mutateIfIdle(false) {
            if (chatDispatchGate.get()) return@mutateIfIdle false
            if (chatSessions.get(id) != null) {
                activeSession = id
                true
            } else false
        }

        @android.webkit.JavascriptInterface
        fun renameSession(id: String, title: String): Boolean = ChatRunner.mutateIfIdle(false) {
            if (chatDispatchGate.get()) return@mutateIfIdle false
            runCatching { chatSessions.rename(id, title) }.isSuccess
        }

        @android.webkit.JavascriptInterface
        fun deleteSession(id: String): Boolean = ChatRunner.mutateIfIdle(false) {
            if (chatDispatchGate.get()) return@mutateIfIdle false
            val ok = chatSessions.delete(id)
            if (ok && activeSession == id) {
                activeSession = chatSessions.list().firstOrNull()?.id
            }
            ok
        }

        @android.webkit.JavascriptInterface
        fun clearChat() {
            ChatRunner.mutateIfIdle(Unit) {
                if (chatDispatchGate.get()) return@mutateIfIdle
                val sid = activeSession
                if (sid != null) {
                    chatSessions.clear(sid)
                    val fresh = chatSessions.create("Chat", activeWork)
                    activeSession = fresh
                }
                chatError = null
            }
        }

        /** Bind the active session to a provider ("" or null = follow the
         *  globally active provider). Feature: per-chat model. */
        @android.webkit.JavascriptInterface
        fun bindProviderForSession(providerId: String): Boolean =
            ChatRunner.mutateIfIdle(false) {
                if (chatDispatchGate.get()) return@mutateIfIdle false
                val sid = activeSession ?: return@mutateIfIdle false
                runCatching {
                    chatSessions.bindProvider(sid, providerId.ifBlank { null })
                }.isSuccess
            }

        /** Feature: voice chat — on-device speech recognition; the transcript
         *  is sent as a normal (L0/L7) message. Requires RECORD_AUDIO. */
        @android.webkit.JavascriptInterface
        fun startVoiceInput(): Boolean {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
                // SpeechRecognizer must be created/started on the main thread;
                // this runs on the JS-bridge thread (root cause of the no-op).
                ui { beginVoiceListening() }
                return true
            }
            micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            return true
        }

        /** Stop a listening voice session (user tapped the mic again). */
        @android.webkit.JavascriptInterface
        fun stopVoiceInput() {
            voiceListening = false
            runCatching { speechRecognizer?.stopListening() }
        }

        /** Pollable voice state (drives the mic button UI). */
        // -- mini chat over apps (SYSTEM_ALERT_WINDOW overlay service) ---------
        private fun startOverlay() {
            if (!ChatOverlayService.canDrawOver(this@MainActivity)) {
                openOverlaySettings()
                return
            }
            ChatOverlayService.start(this@MainActivity)
            toast("Mini chat overlay ON — stays above other apps")
        }

        private fun stopOverlay() {
            runCatching {
                startService(Intent(this@MainActivity, ChatOverlayService::class.java)
                    .setAction(ChatOverlayService.ACTION_STOP))
            }
            toast("Mini chat overlay OFF")
        }

        @android.webkit.JavascriptInterface
        fun overlayToggle(): String = when {
            ChatOverlayService.isRunning() -> { stopOverlay(); "off" }
            !ChatOverlayService.canDrawOver(this@MainActivity) -> {
                openOverlaySettings(); "permission"
            }
            else -> { startOverlay(); "on" }
        }

        @android.webkit.JavascriptInterface
        fun overlayState(): String = if (ChatOverlayService.isRunning()) "on" else "off"

        @android.webkit.JavascriptInterface
        fun openOverlaySettings() {
            ui {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun voiceState(): String {
            val sr = speechRecognizer
            return JSONObject().put("listening", voiceListening && sr != null)
                .put("available", sr != null).toString()
        }

        /** Feature: share chat — export the active session to the Android
         *  system share sheet (works with Telegram/WhatsApp/email, etc.). */
        @android.webkit.JavascriptInterface
        fun shareChat(): Boolean {
            val sid = activeSession ?: return false
            val text = runCatching { chatSessions.exportText(sid) }.getOrNull() ?: return false
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            runOnUiThread {
                try {
                    startActivity(Intent.createChooser(intent, "Share this chat"))
                } catch (e: Exception) {
                    toast("Share failed: " + e.message)
                }
            }
            return true
        }

        /** Feature: easy copy — put text on the Android clipboard (per-answer
         *  copy button in the chat). */
        @android.webkit.JavascriptInterface
        fun copyText(text: String): Boolean {
            ui {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("lola", text))
                toast("Copied to clipboard")
            }
            return true
        }

        /** Feature: code/HTML preview — read a work file (capped at 256 KB)
         *  so the WebView can render it in the preview modal. */
        @android.webkit.JavascriptInterface
        fun readFilePreview(workId: String, fileId: String): String {
            val wf = worksStore.files(workId).firstOrNull { it.fileId == fileId }
                ?: return JSONObject().put("error", "file not found in this work").toString()
            val f = File(wf.path)
            if (!f.isFile) return JSONObject().put("error", "file missing on disk").toString()
            val cap = 256 * 1024
            val content = try {
                // bounded read (Kotlin 1.9 has no readText(limit)): at most cap+1 chars
                f.inputStream().bufferedReader().use { r ->
                    val sb = StringBuilder()
                    val buf = CharArray(64 * 1024)
                    while (sb.length < cap + 1) {
                        val n = r.read(buf)
                        if (n < 0) break
                        sb.append(buf, 0, n)
                    }
                    sb.toString()
                }
            } catch (e: Exception) {
                return JSONObject().put("error", "read failed: " + e.message).toString()
            }
            return JSONObject()
                .put("name", wf.filename)
                .put("size", f.length())
                .put("truncated", content.length > cap)
                .put("content", if (content.length > cap) content.substring(0, cap) else content)
                .toString()
        }

        @android.webkit.JavascriptInterface
        fun sessionsJson(): String {
            val arr = JSONArray()
            chatSessions.list().take(40).forEach { s ->
                arr.put(JSONObject().put("id", s.id).put("title", s.title)
                    .put("work_id", s.workId ?: JSONObject.NULL)
                    .put("provider_id", s.providerId ?: JSONObject.NULL)
                    .put("created_at", s.createdAt)
                    .put("messages", chatSessions.load(s.id).size)
                    .put("active", s.id == activeSession))
            }
            return JSONObject().put("sessions", arr)
                .put("active_session", activeSession ?: JSONObject.NULL).toString()
        }

        // -- providers ---------------------------------------------------------------

        @android.webkit.JavascriptInterface
        fun providersJson(): String {
            val arr = JSONArray()
            providerStore.list().forEach { arr.put(JSONObject(it.redacted() as Map<String, Any>)) }
            return JSONObject().put("providers", arr)
                .put("active", providerStore.active?.id ?: JSONObject.NULL).toString()
        }

        @android.webkit.JavascriptInterface
        fun saveProvider(json: String): Boolean {
            return try {
                val j = JSONObject(json)
                val requestedId = j.optString("id", "")
                val existing = requestedId.takeIf { it.isNotBlank() }?.let { providerStore.get(it) }
                require(requestedId.isBlank() || existing != null) { "Provider no longer exists." }
                val draft = Provider(
                    id = existing?.id ?: "p" + System.currentTimeMillis().toString(36),
                    name = j.optString("name", "provider"),
                    baseUrl = j.optString("base_url").trimEnd('/'),
                    apiKey = j.optString("api_key"),
                    model = j.optString("model"),
                    enabled = j.optBoolean("enabled", false),
                    format = j.optString("format", existing?.format ?: "openai"),
                )
                val p = ProviderEditPolicy.merge(existing, draft)
                providerStore.save(p)
                if (p.enabled) disableOtherProviders(p.id)
                true
            } catch (e: Exception) {
                toast("Provider rejected: " + e.message)
                false
            }
        }

        @android.webkit.JavascriptInterface
        fun removeProvider(id: String): Boolean = providerStore.remove(id)

        @android.webkit.JavascriptInterface
        fun providerEnabled(id: String): Boolean {
            val p = providerStore.get(id) ?: return false
            providerStore.save(p.copy(enabled = true))
            disableOtherProviders(id)
            return true
        }

        /** Disconnect this provider for future requests without deleting the credential.
         *  A request already in flight may finish; the app does not cancel it here.
         */
        @android.webkit.JavascriptInterface
        fun providerDisabled(id: String): Boolean {
            val p = providerStore.get(id) ?: return false
            return try {
                providerStore.save(p.copy(enabled = false))
                true
            } catch (e: Exception) {
                false
            }
        }

        private fun disableOtherProviders(keepId: String) {
            providerStore.list().filter { it.id != keepId && it.enabled }.forEach {
                providerStore.save(it.copy(enabled = false))
            }
        }
    }

    companion object {
        const val UI_HTML = "file:///android_asset/index.html"
        /** Live main activity (for session handoff to the overlay service). */
        private var live: MainActivity? = null
        fun state(): String? = live?.activeSession
    }
}

/** DocumentFile adapter over the pure [FolderRef.Resolver] core, so all
 *  traversal + security rules live (and are tested) in one place. */
private class DocResolver(private val ctx: Context, private val df: DocumentFile) : FolderRef.Resolver {
    override val name: String? get() = df.name
    override val isFolder: Boolean get() = df.isDirectory()
    override val isFile: Boolean get() = df.isFile()
    override val uri: String? get() = df.uri?.toString()
    override fun children(): List<FolderRef.Resolver> =
        df.listFiles().map { DocResolver(ctx, it) }
    override fun child(n: String): FolderRef.Resolver? = df.findFile(n)?.let { DocResolver(ctx, it) }
    override fun sizeBytes(): Long = df.length()
}
