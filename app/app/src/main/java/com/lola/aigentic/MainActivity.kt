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
    @Volatile private var appLocked=false
    private var authInFlight=false
    private var promptedSinceLock=false
    private var authSignal:android.os.CancellationSignal?=null
    private var authCompletion:((Boolean,String)->Unit)?=null
    private val credentialResult=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){ result ->
        completeAuth(result.resultCode==android.app.Activity.RESULT_OK,if(result.resultCode==android.app.Activity.RESULT_OK)"Authenticated" else "Authentication cancelled")
    }
    private fun requireUnlocked(){check(!appLocked){"LOLA is locked"}}
    private inline fun <T> guarded(block:()->T):T {requireUnlocked();return block()}
    private fun applySecurityFlags(){
        val enabled=AppSecurity.enabled(this)
        if(enabled)window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        if(Build.VERSION.SDK_INT>=31)window.setHideOverlayWindows(enabled)
    }
    private fun completeAuth(ok:Boolean,detail:String){
        if(!authInFlight)return
        authInFlight=false
        authSignal=null
        val callback=authCompletion
        authCompletion=null
        callback?.invoke(ok,detail)
        if(AppSecurity.enabled(this)&&!appLocked&&!isFinishing&&!isDestroyed&&
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))showLocked()
    }
    private fun authenticate(callback:(Boolean,String)->Unit){
        if(authInFlight)return
        authInFlight=true;authCompletion=callback
        try {
            authSignal=AppSecurity.authenticate(this,{credentialResult.launch(it)}){ok,detail->completeAuth(ok,detail)}
        }catch(_:Exception){completeAuth(false,"System authentication unavailable")}
    }
    private fun showLocked(){
        appLocked=true
        staticPreviewDialog?.dismiss()
        promptedSinceLock=false
        if(::webView.isInitialized){webView.onPause();webView.visibility=android.view.View.GONE}
        runCatching{tts?.stop()}
        runCatching{stopService(Intent(this,ChatOverlayService::class.java))}
        val layout=android.widget.LinearLayout(this).apply{
            orientation=android.widget.LinearLayout.VERTICAL
            gravity=android.view.Gravity.CENTER
            setPadding(32,32,32,32)
            setBackgroundColor(0xff212121.toInt())
        }
        val label=android.widget.TextView(this).apply{
            text="LOLA Aigentic · Locked";textSize=22f;setTextColor(0xffeeeeee.toInt())
            gravity=android.view.Gravity.CENTER
        }
        val button=android.widget.Button(this).apply{text="Unlock with biometrics or PIN";setOnClickListener{unlockApp()}}
        layout.addView(label);layout.addView(button)
        setContentView(layout)
        splashOnLoad?.invoke()
    }
    private fun unlockApp(){
        if(!appLocked||authInFlight)return
        promptedSinceLock=true
        authenticate{ok,detail->
            if(isFinishing||isDestroyed)return@authenticate
            if(ok){
                appLocked=false
                if(!::webView.isInitialized)setContentView(buildWebView())
                else {
                    (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                    webView.visibility=android.view.View.VISIBLE
                    setContentView(webView);webView.onResume()
                }
            }else toast(detail)
        }
    }
    private fun configureLock(enabled:Boolean){
        requireUnlocked()
        if(enabled==AppSecurity.enabled(this))return
        authenticate{ok,detail->
            if(isFinishing||isDestroyed)return@authenticate
            if(ok&&AppSecurity.persist(this,enabled)){
                applySecurityFlags()
                if(enabled)stopService(Intent(this,ChatOverlayService::class.java))
                toast(if(enabled)"Biometric app lock enabled" else "App lock disabled")
            }else toast(if(ok)"Could not save security setting" else detail)
            if(::webView.isInitialized)webView.evaluateJavascript("loadPrefs();",null)
        }
    }
    override fun onResume(){
        super.onResume()
        if(appLocked&&!promptedSinceLock&&!authInFlight)unlockApp()
        if(starterPageReady && !appLocked)maybeStarterSetup()
    }
    override fun onStop(){
        super.onStop()
        if(AppSecurity.enabled(this)&&!appLocked)showLocked()
    }
    private lateinit var modelStore: ModelStore
    private lateinit var providerStore: ProviderStore
    private lateinit var worksStore: WorksStore
    private lateinit var chatSessions: ChatSessions
    private val archiveBrain by lazy { BrainMemory.forRoot(filesDir) }
    private val knowledge by lazy { KnowledgeStore(applicationContext) }
    private var staticPreviewDialog:android.app.AlertDialog?=null
    private fun shareOnlineRecall():Boolean = getSharedPreferences("lola",Context.MODE_PRIVATE).getBoolean("brain_online_cross",false)
    private val chatClient = ChatClient()
    private val chatAgent: ChatAgent by lazy {
        val tools: AgentTools = agentTools()
        ChatAgent(chatClient, tools)
    }

    /** Auto CPU throttling: one heavy job at a time; yield while the SoC
     *  reports thermal pressure or the device is idle. */
    private val powerManager by lazy { getSystemService(Context.POWER_SERVICE) as PowerManager }
    private val workGate = WorkGate({ pressureLevel() })
    @Volatile private var prefs: Preferences = Preferences()
    private var tts: android.speech.tts.TextToSpeech? = null

    @Volatile private var activeModelId: String? = null
    @Volatile private var activeWork: String? = null
    @Volatile private var activeSession: String? = null
    private var lastChat = 0L

    @Volatile private var importState: String? = null   // null=done, else phase text
    @Volatile private var importPct = -1
    @Volatile private var chatPending = false
    @Volatile private var pendingSession: String? = null
    @Volatile private var chatPhase = "Idle"
    @Volatile private var onlinePreview = ""

    // -- HuggingFace recommended GGUF catalog + download ----------------------
    data class RecModel(val id: String, val name: String, val repo: String,
                        val file: String, val approxBytes: Long, val note: String, val revision: String = "main")

    /** Curated small models — all fit comfortably on a phone's storage;
     *  recommended for local inference servers (Ollama/llama.cpp). */
    // Every URL here verified live against huggingface.co (resolve/main)
    // with a ranged GET (206) on 2026-10-04; sizes are the exact
    // content-lengths from the HF API — not estimates.
    val RECOMMENDED_MODELS: List<RecModel> = listOf(
        RecModel(BootstrapModel.ID, "LOLA Starter (original SmolLM2)", BootstrapModel.REPO, BootstrapModel.FILE, BootstrapModel.BYTES, "88.2 MB; small basic chat; SHA-256 pinned; upstream Apache 2.0", BootstrapModel.REVISION),
        RecModel("qwen25-coder-05b", "Qwen2.5-Coder 0.5B", "Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF", "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf", 491_400_064L, "Turbo coding; Apache 2.0", "ebb2015119c907b064c512bf053e945850b5875f"),
        RecModel("qwen25-coder-15b", "Qwen2.5-Coder 1.5B", "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF", "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf", 1_117_320_768L, "Recommended CODE and ANALYSIS; Apache 2.0", "f86cb2c1fa58255f8052cc32aeede1b7482d4361"),
        RecModel("qwen25-coder-3b", "Qwen2.5-Coder 3B", "Qwen/Qwen2.5-Coder-3B-Instruct-GGUF", "qwen2.5-coder-3b-instruct-q4_k_m.gguf", 2_104_932_800L, "Optional deeper analysis; review Qwen Research license; slower", "f74adce6aa16316c625447af059dbebe4983757c"),
        RecModel("qwen25-chat-05b", "Qwen2.5 0.5B Instruct", "Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf", 491_400_032L, "Fast CHAT; Apache 2.0", "9217f5db79a29953eb74d5343926648285ec7e67"),
        RecModel("tinyllama-11b", "TinyLlama 1.1B (chat)", "TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF", "tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf", 668_788_096L, "validated in CI; the reference 1.1B"),
        RecModel("llama32-1b", "Llama 3.2 1B", "lmstudio-community/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-Q4_K_M.gguf", 807_690_688L, "Meta 3.2 small instruct"),
        RecModel("qwen25-15b-instruct", "Qwen2.5 1.5B Instruct", "Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf", 1_117_320_736L, "strong general chat; Q4_K_M", "91cad51170dc346986eccefdc2dd33a9da36ead9"),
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
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> -> if (uris.isNotEmpty()) ui { startImport(uris) } }

    private var pendingSourceExport: String? = null
    private val exportSource = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        val body = pendingSourceExport
        pendingSourceExport = null
        if (uri != null && body != null) {
            Thread {
                try {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                        ?: error("Cannot open export destination")
                    toast("Source copy exported")
                } catch (e: Exception) { toast("Export failed: " + e.message) }
            }.start()
        }
    }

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
        providerStore = ProviderStore(File(filesDir, "providers"),AndroidCredentialVault)
        worksStore = WorksStore(File(filesDir, "works"))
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
        applySecurityFlags()
        if(AppSecurity.enabled(this))showLocked() else setContentView(buildWebView())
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
        authCompletion=null
        authInFlight=false
        authSignal?.cancel()
        if(::webView.isInitialized){webView.removeJavascriptInterface("Lola");webView.stopLoading();webView.destroy()}
        runCatching { speechRecognizer?.destroy() }
        tts?.shutdown()
        if (live === this) live = null
        super.onDestroy()
    }

    private fun blockedWebResource()=android.webkit.WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap<String,String>(),java.io.ByteArrayInputStream(ByteArray(0)))
    private fun buildWebView(): WebView {
        val loader=androidx.webkit.WebViewAssetLoader.Builder()
            .addPathHandler("/assets/",androidx.webkit.WebViewAssetLoader.AssetsPathHandler(this)).build()
        webView = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                allowFileAccess=false;allowContentAccess=false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs=false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs=false
                mixedContentMode=android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically=false
                setSupportMultipleWindows(false)
            }
            addJavascriptInterface(Bridge(), "Lola")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view:WebView?,url:String?):Boolean=true
                override fun shouldInterceptRequest(view:WebView?,request:WebResourceRequest?):android.webkit.WebResourceResponse? {
                    val uri=request?.url ?: return blockedWebResource()
                    if(uri.toString()!=UI_HTML || request.isForMainFrame==false)return blockedWebResource()
                    return loader.shouldInterceptRequest(uri)?:blockedWebResource()
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if(url==UI_HTML){
                        splashOnLoad?.invoke()
                        starterPageReady = true
                        maybeStarterSetup()
                    }
                }
            }
        }
        webView.loadUrl(UI_HTML)
        return webView
    }

    /** Untrusted HTML is never loaded in the privileged application WebView. */
    private fun showStaticPreview(html:String){
        requireUnlocked()
        val preview=WebView(this).apply{
            settings.javaScriptEnabled=false
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            settings.blockNetworkLoads=true
            settings.domStorageEnabled=false
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView?,request:WebResourceRequest?):Boolean=true
                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view:WebView?,url:String?):Boolean=true
                override fun shouldInterceptRequest(view:WebView?,request:WebResourceRequest?):android.webkit.WebResourceResponse=blockedWebResource()
            }
        }
        val dialog=android.app.AlertDialog.Builder(this).setTitle("Static HTML preview · scripts disabled").setView(preview).setPositiveButton("Close",null).create()
        staticPreviewDialog?.dismiss()
        staticPreviewDialog=dialog
        dialog.setOnDismissListener{preview.stopLoading();preview.destroy();if(staticPreviewDialog===dialog)staticPreviewDialog=null}
        dialog.show()
        preview.loadDataWithBaseURL(null,html,"text/html","UTF-8",null)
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
        if(appLocked)return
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

    private fun hfUrl(rec: RecModel): String =
        "https://huggingface.co/${rec.repo}/resolve/${rec.revision}/${rec.file}"

    private var starterPageReady = false
    private var starterPrompted = false
    private var starterAttempted = false

    /** First-launch consent only; no replacement of an existing imported model. */
    private fun maybeStarterSetup() {
        if (isFinishing || isDestroyed || appLocked || !starterPageReady || starterAttempted) return
        val settings = getSharedPreferences("lola", Context.MODE_PRIVATE)
        val choice = settings.getString("starter_download_choice", "").orEmpty()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        val busy = hfDownloadState != null || LocalGguf.isBusy() || importState != null || bundledState != null
        when(BootstrapModel.decide(modelStore.listModels().isNotEmpty(), appLocked, busy, choice,
            connected, unmetered, cacheDir.usableSpace)) {
            BootstrapModel.Decision.NO_CONSENT -> if(!starterPrompted) {
                starterPrompted = true
                android.app.AlertDialog.Builder(this)
                    .setTitle("Set up offline LOLA")
                    .setMessage("Download the original 88.2 MB starter model from Hugging Face? Basic chat only. You may import your own GGUF instead. Requires about 311 MB temporary free storage.")
                    .setPositiveButton("Wi-Fi / unmetered") { _, _ ->
                        settings.edit().putString("starter_download_choice", "wifi").apply()
                        maybeStarterSetup()
                    }
                    .setNeutralButton("Any network") { _, _ ->
                        settings.edit().putString("starter_download_choice", "any").apply()
                        maybeStarterSetup()
                    }
                    .setNegativeButton("Skip / import my own") { _, _ ->
                        settings.edit().putString("starter_download_choice", "declined").apply()
                    }.show()
            }
            BootstrapModel.Decision.DOWNLOAD -> {
                starterAttempted = true
                startHfDownload(RECOMMENDED_MODELS.first { it.id == BootstrapModel.ID }, bootstrap = true)
            }
            BootstrapModel.Decision.WAIT_SPACE -> toast("Starter requires about 311 MB free storage. You can retry in Model Store.")
            BootstrapModel.Decision.WAIT_NETWORK, BootstrapModel.Decision.WAIT_WIFI ->
                toast("Starter download waiting for your selected network. Reopen LOLA or use Model Store to retry.")
            else -> Unit
        }
    }

    /** Public model downloads only. Never forward a provider credential. */
    private fun startHfDownload(rec: RecModel, bootstrap: Boolean = false) {
        if (hfDownloadState != null || LocalGguf.isBusy() || importState != null || bundledState != null) {
            toast("Model operation busy"); return
        }
        if (modelStore.get(rec.id) != null) { toast("Already imported; assign it in Model Store"); return }
        if (cacheDir.usableSpace < rec.approxBytes * 2 + 128L * 1024 * 1024) {
            toast("Insufficient storage for temporary copy and imported model"); return
        }
        if (!workGate.begin("hf-download", 0)) { toast("Busy — retry later"); return }
        hfDownloadState = "resolving"; hfDownloadPct = -1; hfDownloadBytes = 0; hfDownloadTotal = rec.approxBytes
        Thread {
            var tmp: File? = null
            var conn: java.net.HttpURLConnection? = null
            try {
                val f = File.createTempFile("hf_", ".gguf", cacheDir)
                tmp = f
                val c = (java.net.URL(hfUrl(rec)).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept-Encoding", "identity")
                }
                conn = c
                val code = c.responseCode
                if (code == 401 || code == 403) error("Model requires access approval; open model page and import manually")
                if (code != 200) error("Model download HTTP $code")
                check(c.url.protocol == "https") { "Insecure model redirect rejected" }
                val expected = c.contentLengthLong
                val pinned = rec.revision != "main"
                if (pinned && expected > 0 && expected != rec.approxBytes) error("Pinned model size mismatch")
                hfDownloadTotal = if (expected > 0) expected else rec.approxBytes
                val ceiling = if (pinned) rec.approxBytes else rec.approxBytes + 64L * 1024 * 1024
                c.inputStream.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(512 * 1024)
                        var got = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            got += n
                            check(got <= ceiling) { "Download exceeds catalog size" }
                            out.write(buf, 0, n)
                            hfDownloadBytes = got
                            hfDownloadPct = (got * 100 / hfDownloadTotal.coerceAtLeast(1)).toInt().coerceIn(0,99)
                        }
                    }
                }
                check(!pinned || f.length() == rec.approxBytes) { "Incomplete pinned model" }
                check(expected <= 0 || f.length() == expected) { "Incomplete download" }
                if (rec.id == BootstrapModel.ID) {
                    check(BootstrapModel.verified(f.length(), ModelStore.sha256File(f))) { "Starter GGUF checksum mismatch" }
                }
                val rec2 = modelStore.importModel(f, modelId = rec.id, filename = rec.file,
                    onProgress = { phase, pct -> hfDownloadState = phase; hfDownloadPct = pct },
                    onYield = { workGate.maybeThrottle() })
                if (activeModelId == null) {
                    activeModelId = rec2.modelId
                    ModelStore.saveActiveModelId(File(filesDir, "models"), rec2.modelId)
                    if (bootstrap && rec2.modelId == BootstrapModel.ID) LocalGguf.setOffline(File(filesDir, "models"), true)
                }
                toast("Imported ${rec2.modelId}; assign CHAT, CODE or ANALYSIS")
            } catch (e: Exception) {
                toast("Model download/import failed: " + (e.message ?: e.javaClass.simpleName))
            } finally {
                conn?.disconnect(); tmp?.delete()
                hfDownloadState = null; hfDownloadPct = -1; workGate.end()
            }
        }.start()
    }

    private fun startImport(uris: List<Uri>) {
        if (importState != null || LocalGguf.isBusy()) { toast("Model engine or importer busy"); return }
        val queue = uris.distinct()
        if (queue.size > 16) { toast("Select at most 16 GGUF files per batch"); return }
        if (!workGate.begin("import", 0)) { toast("Busy — retry after current operation"); return }
        importState = "preparing batch"
        importPct = -1
        Thread {
            var done = 0
            try {
                queue.forEachIndexed { index, uri ->
                    var temp: File? = null
                    try {
                        val prefix = "${index + 1}/${queue.size}"
                        importState = "$prefix copying"
                        importPct = -1
                        val filename = runCatching {
                            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                if (it.moveToFirst()) it.getString(0) else null
                            }
                        }.getOrNull() ?: "model.gguf"
                        val f = File.createTempFile("gguf_import_", ".gguf", cacheDir)
                        temp = f
                        contentResolver.openInputStream(uri)?.use { input ->
                            f.outputStream().use { output -> input.copyTo(output, 1024 * 1024) }
                        } ?: error("Cannot open selected file")
                        val rec = modelStore.importModel(f, filename = filename,
                            onProgress = { phase, pct -> importState = "$prefix $phase"; importPct = pct },
                            onYield = { workGate.maybeThrottle() })
                        if (activeModelId == null || modelStore.get(activeModelId ?: "") == null) {
                            activeModelId = rec.modelId
                            ModelStore.saveActiveModelId(File(filesDir, "models"), rec.modelId)
                        }
                        done++
                    } catch (e: Exception) {
                        toast("File ${index + 1} failed: " + (e.message ?: e.javaClass.simpleName))
                    } finally { temp?.delete() }
                }
            } finally {
                importState = null
                importPct = -1
                workGate.end()
                toast("Imported $done of ${queue.size} model files")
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

    private fun addFilesToWork(uris: List<Uri>) {
        val workId = activeWork ?: worksStore.createWork("Work ${worksStore.works().size + 1}")
        if (activeWork != workId) {
            activeWork = workId
            saveActiveWork(workId)
        }
        var added = 0
        for (uri in uris) {
            val name = runCatching {
                contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
                    if(cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
            try {
                val tmp = File(cacheDir, "work_" + System.nanoTime().toString(36))
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                } ?: continue
                worksStore.addFile(workId, tmp, name)
                tmp.delete()
                added++
            } catch (e: Exception) {
                toast("Could not attach $name: " + e.message)
            }
        }
        if (added > 0) toast("Attached $added file(s) to work")
    }

    // -- work folders (reference + on-demand read; NO copy) ---------------------------

    /** Persist a SAF folder reference in the work. Files inside stay where
     *  they are; the app lists/reads them on demand (the LLM/agent decides
     *  what to read). */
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
            worksStore.addFolder(workId, name, uri.toString())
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

    private fun workFolders(workId: String? = activeWork): List<WorkFolder> {
        val wid = workId ?: return emptyList()
        return worksStore.folders(wid)
    }

    private fun docRoot(wf: WorkFolder): FolderRef.Resolver? =
        DocumentFile.fromTreeUri(this, Uri.parse(wf.uri))?.let { DocResolver(this, it) }

    /** Recursively list files in a folder reference (pure core: depth/entry
     *  caps, traversal-safe). */
    private fun listFolderRef(wf: WorkFolder): List<FolderRef.FileNode> =
        docRoot(wf)?.let { FolderRef.list(it) } ?: emptyList()

    private fun folderSummary(fid: String, workId: String? = activeWork): String {
        val wf = workFolders(workId).firstOrNull { it.folderId == fid }
            ?: return "E1 observed: ${fid.ifBlank { "no" }} folder(s) — " +
                workFolders(workId).joinToString(", ") { "\"${it.folderId}\": \"${it.name}\" (pick one for read_folder_file)" }
        val files = listFolderRef(wf)
        val lines = files.take(120).joinToString("; ") { (p, len) -> "$p (${len}B)" }
        return "E1 observed: folder \"${wf.name}\" ($fid) contains ${files.size} file(s): " +
            (lines.ifEmpty { "(empty or unreadable)" } + if (files.size > 120) " …truncated" else "")
    }

    private fun readFolderFileRef(fid: String, name: String, workId: String? = activeWork): String {
        val wf = workFolders(workId).firstOrNull { it.folderId == fid }
            ?: throw AgentTools.AgentToolsError("folder not found: $fid")
        val root = docRoot(wf) ?: throw AgentTools.AgentToolsError("cannot open folder")
        val node = try {
            FolderRef.resolve(root, name)
        } catch (e: FolderRef.RefError) {
            throw AgentTools.AgentToolsError(e.message ?: "bad path")
        }
        val u = node.uri ?: throw AgentTools.AgentToolsError("no uri for file")
        val content = contentResolver.openInputStream(Uri.parse(u))?.use { FastContext.readBounded(it) }
            ?: throw AgentTools.AgentToolsError("cannot read $name")
        return "E2 cited-local: \"${wf.name}/${name.trim()}\" (bounded excerpt): " + content.take(4000)
    }

    // -- chat (multi-session + agent) ------------------------------------------------------------

    private fun ensureSession(): String {
        activeSession?.let { sid -> if (chatSessions.get(sid) != null) return sid }
        val sid = chatSessions.create("Chat", activeWork)
        activeSession = sid
        return sid
    }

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

    private fun workContext(workId: String? = activeWork): String {
        val w = worksStore.works().firstOrNull { it["id"] == workId } ?: return "no active work"
        val files = (w["files"] as List<WorkFile>).joinToString(", ") { it.filename }
        return "work \"${w["name"]}\" with files: ${files.ifEmpty { "(none)" }}"
    }

    @Synchronized
    private fun runChat(text: String, useAgent: Boolean): Boolean {
        if(appLocked)return false
        if (chatPending) { toast("A chat is already running; stop local inference or wait for completion"); return false }
        val msg = text.trim()
        if (msg.isEmpty()) return false
        val sid = ensureSession()
        chatPending = true
        pendingSession = sid
        chatError = null
        chatPhase = "Routing request"
        onlinePreview = ""
        val requestWork = chatSessions.get(sid)?.workId
        lastChat = System.currentTimeMillis()
        Thread {
          try {
            val bound = chatSessions.get(sid)?.providerId
                ?.takeIf { it != null && it.isNotBlank() }
                ?.takeIf { pid -> providerStore.get(pid) != null }
            val offline = LocalGguf.offline(File(filesDir, "models"))
            val provider = if (offline) null else bound?.let { providerStore.get(it) } ?: providerStore.active
            val history = chatSessions.recent(sid)
            var reply: String
            val root = File(filesDir, "models")
            val localRoute = offline || (provider == null && LocalGguf.selected(root))
            chatPhase = "Retrieving chat brain"
            val invocation=runCatching{knowledge.invocation(msg)}
            val profile=invocation.getOrNull()
            val query=profile?.request?:msg
            val blockedPrivate=!localRoute&&!KnowledgeRouting.isCommand(msg)&&!BrainMemory.isCommand(msg)&&(KnowledgeRouting.privateAttachment(msg)||(useAgent&&requestWork!=null&&FastContext.wantsEvidence(msg)))
            val command=if(blockedPrivate)"[LOCAL access] Select Local Only to inspect or attach private workspace files. No files were sent to the provider." else archiveBrain.command(msg,"chat",sid)?:knowledge.command(msg,requestWork)
                ?:invocation.exceptionOrNull()?.let{"[AGENT PROFILE] "+it.message}
            val memory=if(command==null&&(localRoute||provider!=null)&&(profile==null||localRoute))runCatching {
                val old=archiveBrain.context(query,"chat",sid,online=!localRoute,crossOnline=shareOnlineRecall())
                KnowledgeRouting.merge(old,if(localRoute)knowledge.context(query,requestWork)else "")
            }.onFailure { chatError="Memory lookup: "+it.message }.getOrDefault("") else ""
            val memoryHistory=if(memory.isBlank())emptyList() else listOf(ChatMessage("memory",memory))
            val augmentedHistory=history+memoryHistory
            chatSessions.append(sid, ChatMessage("user",msg,localOnly=localRoute||command!=null||profile!=null||provider==null))
            if(command!=null) {
                reply=command
            } else if(profile!=null){
                reply=if(!localRoute)"[AGENT PROFILE] Select Local Only and an imported GGUF to run a custom agent." else try{
                    chatPhase="Custom agent: "+profile.name
                    LocalGguf.answer(root,profile.request,augmentedHistory,KnowledgeRouting.template(prefs.template,profile),"main:"+sid)
                }catch(e:Exception){"[LOCAL error] "+e.message}
            } else if (useAgent && PatchPreview.requested(msg) && (!localRoute || requestWork == null)) {
                reply = "Patch preview requires Local Only mode and a Work chat with an imported source file."
            } else if (useAgent && localRoute && requestWork != null && (FastContext.wantsEvidence(msg) || PatchPreview.requested(msg)) && !LocalWebsiteProject.matches(msg)) {
                chatPhase = "Searching selected workspace"
                reply = try {
                    val candidates = mutableListOf<FastContext.Candidate>()
                    for (f in worksStore.files(requestWork)) {
                        val source = File(f.path)
                        val revision = requestWork + ":" + f.fileId + ":" + source.length() + ":" + source.lastModified()
                        candidates += FastContext.Candidate(f.filename,revision) { FastContext.readBounded(source) }
                    }
                    for (folder in worksStore.folders(requestWork).take(4)) {
                        val resolver = docRoot(folder) ?: continue
                        for (node in FolderRef.list(resolver)) {
                            candidates += FastContext.Candidate(folder.name + "/" + node.path) {
                                val uri = FolderRef.resolve(resolver,node.path).uri ?: error("Missing file URI")
                                contentResolver.openInputStream(Uri.parse(uri))?.use { FastContext.readBounded(it) }.orEmpty()
                            }
                        }
                    }
                    val found = FastContext.search(msg,candidates)
                    if (found.explicitMissing.isNotEmpty()) {
                        "Cannot uniquely locate: " + found.explicitMissing.joinToString(", ") + ". Select the correct workspace or specify the relative path."
                    } else if (found.hits.isEmpty()) {
                        "No relevant readable source located. " + found.coverage() + " Specify a filename or symbol, or use Chat mode for a general coding question."
                    } else {
                        chatSessions.append(sid, ChatMessage("tool", found.coverage() + "\nSelected sources: " + found.hits.joinToString("; ") { it.path + ":" + it.first + "-" + it.last + (it.symbol?.let { s -> " (" + s + ")" } ?: "") }))
                        chatPhase = "Preparing evidence-based answer"
                        if (PatchPreview.requested(msg)) {
                            val hit = found.hits.singleOrNull() ?: error("Specify one exact source filename for a patch preview")
                            require(FastContext.requestedNames(msg).size == 1) { "Specify one exact source filename" }
                            val source = worksStore.files(requestWork).singleOrNull { it.filename == hit.path }
                                ?: error("Patch preview requires an unambiguous imported file, not a folder reference")
                            val file = File(source.path)
                            val snapshot = PatchPreview.snapshot(hit.path,file)
                            val (proposal,diff)=PatchPreview.generateChecked(snapshot,generate={retry->
                                chatPhase=if(retry)"Repairing invalid patch format (one retry)" else "Generating patch"
                                val request=PatchPreview.prompt(msg,hit)+if(retry)"\nPrevious output failed schema or source-anchor validation. Return exactly one valid JSON object using verbatim original lines." else ""
                                LocalGguf.answer(root,request,memoryHistory,prefs.template,"main:"+sid,
                                    maxTokensOverride=512,timeoutSeconds=240,roleOverride="CODE")
                            },sourceUnchanged={PatchPreview.snapshot(hit.path,file).sha256==snapshot.sha256},
                                outcome={event->runCatching{knowledge.recordPatchOutcome(requestWork,event)};Unit})
                            chatPhase="Verifying patch anchor"
                            if (PatchPreview.wantsCopy(msg)) {
                                val modified=PatchPreview.applyToText(snapshot,proposal)
                                val (wid,created)=worksStore.createPatchedCopy(snapshot.path,modified)
                                chatSessions.append(sid,ChatMessage("tool","Saved separate copy: Work $wid / " + created.filename + " (" + created.sizeBytes + " bytes); original unchanged"))
                                diff + "\n\nPatched copy saved in Work → " + wid + " / " + created.filename + ". Read-back verified; syntax and functional tests NOT RUN."
                            } else diff
                        } else {
                            LocalGguf.answer(root, FastContext.prompt(msg,found), memoryHistory, prefs.template, "main:" + sid,
                                maxTokensOverride = 512, timeoutSeconds = 240, roleOverride = ModelRoles.classify(msg))
                        }
                    }
                } catch (e: Exception) {
                    chatError = "workspace inference: " + e.message
                    "[LOCAL error] " + e.message
                }
            } else if (localRoute && (!useAgent || ((FastContext.direct(msg) || (requestWork==null && memory.isNotBlank() && BrainMemory.reuseIntent(msg))) && !LocalWebsiteProject.matches(msg)))) {
                reply = try {
                    LocalGguf.answer(File(filesDir, "models"), msg, augmentedHistory, prefs.template, "main:" + sid)
                } catch (e: Exception) {
                    chatError = "local GGUF: " + e.message
                    "[LOCAL error] " + e.message
                }
            } else if (useAgent && localRoute && LocalWebsiteProject.matches(msg)) {
                chatSessions.append(sid, ChatMessage("agent", "Generating a new website using local GGUF"))
                reply = try {
                    val html = LocalWebsiteProject.generate(msg) { prompt ->
                        LocalGguf.answer(root, prompt, memoryHistory, prefs.template, "main:" + sid,
                            maxTokensOverride = 1024, timeoutSeconds = 300, roleOverride = "CODE")
                    }
                    val (wid, file) = worksStore.createGeneratedWebsite(html)
                    activeWork = wid
                    saveActiveWork(wid)
                    chatSessions.append(sid, ChatMessage("tool", "E1 observed: created workspace " + wid + " / " + file.filename + " (" + file.sizeBytes + " bytes)"))
                    "(GGUF:local) Created " + file.filename + " in Work → Generated website. File read-back verified; browser rendering and code correctness not tested."
                } catch (e: Exception) {
                    chatError = "local website: " + e.message
                    "[LOCAL project error] " + e.message
                }
            } else if(useAgent&&provider!=null&&!localRoute&&requestWork!=null&&FastContext.wantsEvidence(msg)){
                reply="[LOCAL access] Select Local Only to inspect private workspace files. No files were sent to the provider."
            } else if (useAgent && (localRoute||provider==null) && !FastContext.direct(msg) && !(requestWork==null && memory.isNotBlank() && BrainMemory.reuseIntent(msg))) {
                chatPhase = "Planning and checking tools"
                chatSessions.append(sid, ChatMessage("agent", "agent run started (${if (localRoute) "GGUF local" else if (provider == null) "L0 local" else "L7 " + provider.id})"))
                try {
                    val localModel: ((String) -> String)? = if (localRoute) { prompt ->
                        LocalGguf.answer(root, prompt, emptyList(), prefs.template, "main:" + sid,
                            maxTokensOverride = 384, timeoutSeconds = 240, roleOverride = ModelRoles.classify(msg))
                    } else null
                    val res = ChatAgent(chatClient, agentTools(requestWork)).runWithMemory(msg, workContext(requestWork), provider, memory, localModel)
                    res.plan.forEach { s ->
                        chatSessions.append(sid, ChatMessage("tool", "plan: ${s.tool} ${s.args} — ${s.rationale}"))
                    }
                    res.rejected.forEach { chatSessions.append(sid, ChatMessage("tool", "rejected: $it")) }
                    res.observations.forEach { chatSessions.append(sid, ChatMessage("tool", it)) }
                    reply = "(${res.source}) " + res.answer
                    if (res.rejected.isNotEmpty())
                        reply += "\n\n[agent: " + res.rejected.size + " step(s) rejected: " +
                            res.rejected.joinToString("; ") + "]"
                } catch (e: Exception) {
                    chatError = "agent error: " + e.message
                    reply = "[agent failed] " + e.message
                }
            } else if (provider == null) {
                reply = "[L0 · no model bound — honest fallback] No provider enabled and no active GGUF model selected. " +
                    "Add an OpenAI-compatible provider in the Plugins tab (L7-external) for model replies. " +
                    "Your message is stored in this session and used as context once a provider is enabled."
            } else {
                val messages = buildList {
                    add(ChatMessage("system", prefs.template))
                    addAll(ConversationContext.history(history))
                    if(memory.isNotBlank())add(ChatMessage("user",memory))
                    add(ChatMessage("user", msg))
                }
                try {
                    chatPhase = "Waiting for provider"
                    reply = if (provider.format == "openai") chatClient.completeStreaming(provider,messages) { text ->
                        onlinePreview = text
                        chatPhase = "Streaming answer"
                    } else chatClient.complete(provider, messages)
                } catch (e: Exception) {
                    chatError = "provider error: " + e.message
                    reply = if (onlinePreview.isNotBlank()) onlinePreview + "\n\n[Incomplete response: " + e.message + "]"
                        else "[L7 attempt failed] " + e.message + " — check the provider base URL / key / model in the Plugins tab. The message was stored; retry when fixed."
                }
            }
            chatSessions.append(sid, ChatMessage("assistant",reply,localOnly=localRoute||command!=null||profile!=null||provider==null))
          } catch (e: Exception) {
            chatError = "chat failed: " + (e.message ?: e.javaClass.simpleName)
          } catch (e: LinkageError) {
            chatError = "native linkage failed: " + e.javaClass.simpleName
          } finally {
            chatPhase = "Idle"
            onlinePreview = ""
            pendingSession = null
            chatPending = false
          }
        }.start()
        return true
    }

    /** Deterministic local tool observations for the agent (evidence-labeled). */
    private fun agentTools(workId: String? = activeWork): AgentTools {
        fun modelsSummary(): String {
            val ms = modelStore.listModels()
            if (ms.isEmpty()) return "E1 observed: 0 GGUF models imported; active: none"
            return "E1 observed: " + ms.joinToString("; ") {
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
                "\"${it.title}\" (${chatSessions.count(it.id)} msgs)${if (it.id == activeSession) " [ACTIVE]" else ""}"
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
                    activeModelId = activeModelId
                )
                val prov = providerStore.active
                "E1 observed: reachable ${env.reachableLevels.joinToString("")}; " +
                    "active_model=${activeModelId ?: "none"}; provider=${prov?.let { "\"${it.name}\"(" + it.model + ")" } ?: "none"}; " +
                    "session=${activeSession ?: "none"}; work=${activeWork ?: "none"}"
            },
            readFile = { fileId ->
                val wid = workId ?: throw AgentTools.AgentToolsError("no active work")
                val f = worksStore.files(wid).firstOrNull { it.fileId == fileId }
                    ?: throw AgentTools.AgentToolsError("file not found in active work")
                val content = File(f.path).takeIf { it.isFile }?.let { FastContext.readBounded(it).take(4000) } ?: "(empty)"
                "E2 cited-local: ${f.filename} (${f.sizeBytes} bytes): " + content
            },
            listFolder = { fid -> folderSummary(fid, workId) },
            readFolderFile = { fid, name -> readFolderFileRef(fid, name, workId) }
        )
    }

    // -- network ------------------------------------------------------------------------------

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
        fun securityEnabled():Boolean= guarded { AppSecurity.enabled(this@MainActivity) }

        @android.webkit.JavascriptInterface
        fun setSecurityEnabled(enabled:Boolean)= guarded { ui{configureLock(enabled)} }

        @android.webkit.JavascriptInterface
        fun lockNow()= guarded { ui{if(AppSecurity.enabled(this@MainActivity))showLocked()} }

        @android.webkit.JavascriptInterface
        fun staticPreview(html:String):Boolean { requireUnlocked();
            if(html.length>256*1024)return false
            ui{if(!appLocked)showStaticPreview(html)}
            return true
        }

        @android.webkit.JavascriptInterface
        fun hasNetwork(): Boolean = guarded { isNetworkAvailable() }

        @android.webkit.JavascriptInterface
        fun modelsJson(): String { requireUnlocked();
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
                .put("roles", JSONObject(ModelRoles.roles.associateWith { ModelRoles.assigned(File(filesDir, "models"), it) ?: "" }))
                .toString()
        }

        @android.webkit.JavascriptInterface
        fun envelopeJson(): String = guarded {
            Envelope.build(
                runtime = Envelope.RUNTIME_ANDROID,
                models = modelStore.listModels().associate { it.modelId to it.totalParams },
                hasNetwork = isNetworkAvailable(),
                humanAvailable = true,
                activeModelId = activeModelId
            ).toJson() }

        @android.webkit.JavascriptInterface
        fun prefsJson(): String = guarded { prefs.toJson() }

        @android.webkit.JavascriptInterface
        fun applyPrefs(json: String): Boolean { requireUnlocked();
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
        fun speak(text: String) { requireUnlocked(); ttsSpeak(text) }

        @android.webkit.JavascriptInterface
        fun pickGguf() = guarded { ui {
            if (importState != null) { toast("Import already in progress"); return@ui }
            pickGguf.launch(arrayOf("*/*"))
        } }

        @android.webkit.JavascriptInterface
        fun removeModel(id: String): Boolean { requireUnlocked();
            if (LocalGguf.isBusy() || importState != null || hfDownloadState != null || bundledState != null) return false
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
        fun activateModel(id: String): Boolean = guarded { setActiveModel(id) }

        @android.webkit.JavascriptInterface
        fun assignModelRole(role: String, id: String): Boolean { requireUnlocked();
            if (LocalGguf.isBusy() || importState != null) return false
            val root = File(filesDir, "models")
            return runCatching { ModelRoles.assign(root, role, id); true }.getOrDefault(false)
        }

        @android.webkit.JavascriptInterface
        fun exportSourceCopy(name: String, body: String): Boolean { requireUnlocked();
            if (body.length > 256 * 1024 || name.isBlank()) return false
            ui {
                if (pendingSourceExport != null) { toast("Another export is pending"); return@ui }
                pendingSourceExport = body
                val safe = name.substringAfterLast('/').substringAfterLast('\\').take(100)
                try { exportSource.launch("edited-" + safe) } catch (e: Exception) {
                    pendingSourceExport = null; toast("Cannot open export picker")
                }
            }
            return true
        }

        /** Bundled in-repo model metadata (for the UI card). */
        @android.webkit.JavascriptInterface
        fun bundledModelJson(): String { requireUnlocked();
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
        fun bundledModelDownload(id: String) { requireUnlocked();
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
        fun bundledDownloadState(): String = guarded { JSONObject()
            .put("state", bundledState ?: "idle")
            .put("pct", bundledPct)
            .put("bytes", bundledBytes)
            .toString() }

        /** Recommended GGUF catalog (curated for phones). */
        @android.webkit.JavascriptInterface
        fun hfRecommendedJson(): String { requireUnlocked();
            val arr = JSONArray()
            RECOMMENDED_MODELS.forEach { r ->
                arr.put(JSONObject()
                    .put("id", r.id).put("name", r.name).put("repo", r.repo)
                    .put("file", r.file).put("approx_bytes", r.approxBytes)
                    .put("note", r.note).put("revision", r.revision).put("download_url", hfUrl(r)))
            }
            val hasTok = hfToken().isNotBlank()
            return JSONObject().put("models", arr).put("has_token", hasTok).toString()
        }

        /** Download a recommended model from HuggingFace (authenticated
         *  when an huggingface provider with a token exists). */
        @android.webkit.JavascriptInterface
        fun openModelPage(recId: String) { requireUnlocked();
            val rec = RECOMMENDED_MODELS.firstOrNull { it.id == recId } ?: return
            ui { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/" + rec.repo))) }.onFailure { toast("Browser unavailable") } }
        }

        @android.webkit.JavascriptInterface
        fun hfDownload(recId: String) { requireUnlocked();
            val rec = RECOMMENDED_MODELS.firstOrNull { it.id == recId }
            if (rec == null) { toast("Unknown recommended model: $recId"); return }
            ui { startHfDownload(rec) }
        }

        /** Polled by the UI: HF download progress. */
        @android.webkit.JavascriptInterface
        fun hfDownloadState(): String { requireUnlocked();
            return JSONObject()
                .put("state", hfDownloadState ?: "idle")
                .put("pct", hfDownloadPct)
                .put("total", hfDownloadTotal)
                .put("bytes", hfDownloadBytes)
                .toString()
        }

        /** Polled by the UI: current session log + import/chat pending state. */
        @android.webkit.JavascriptInterface
        fun chatState(): String { requireUnlocked();
            val sid=activeSession
            val session=sid?.let { chatSessions.get(it) }
            val page=sid?.let { chatSessions.page(it,limit=80) } ?: ChatSessions.Page(emptyList(),0,false)
            return pageJson(page,session)
                .put("active_title",session?.title ?: "New chat")
                .put("active_session", sid ?: JSONObject.NULL)
                .put("active_work", activeWork ?: JSONObject.NULL)
                .put("import_state", importState ?: "idle")
                .put("import_pct", importPct)
                .put("chat_pending", chatPending)
                .put("chat_phase", chatPhase)
                .put("pending_session", pendingSession ?: JSONObject.NULL)
                .put("local_preview", if (sid != null && sid == pendingSession) (onlinePreview.ifEmpty { LocalGguf.preview("main:" + sid) }) else "")
                .put("local_status", LocalGguf.status())
                .put("local_busy", LocalGguf.isBusy())
                .put("chat_elapsed", if (chatPending) ((System.currentTimeMillis()-lastChat)/1000).coerceAtLeast(0) else 0)
                .put("chat_error", chatError ?: JSONObject.NULL)
                .toString()
        }

        private fun pageJson(page:ChatSessions.Page,session:ChatSessions.Session?):JSONObject {
            val arr=JSONArray()
            page.entries.forEach { arr.put(JSONObject().put("row",it.row).put("role",it.message.role).put("content",it.message.content)) }
            return JSONObject().put("messages",arr)
                .put("session_key",session?.let { it.id+"@"+it.createdAt } ?: "")
                .put("history_before",page.before).put("history_more",page.hasOlder).put("history_total",page.total)
        }

        @android.webkit.JavascriptInterface
        fun historyPage(before:Long):String { requireUnlocked();
            val sid=activeSession ?: return pageJson(ChatSessions.Page(emptyList(),0,false),null).toString()
            return pageJson(chatSessions.page(sid,before,80),chatSessions.get(sid)).toString()
        }

        // -- works ---------------------------------------------------------------

        /** Active work's file/folder manifest as JSON (for the + attach menu). */
        @android.webkit.JavascriptInterface
        fun workFilesJson(): String { requireUnlocked();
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
        fun workChat(workId: String): String { requireUnlocked();
            val w = worksStore.works().firstOrNull { it["id"] == workId } ?: return ""
            activeWork = workId
            saveActiveWork(workId)
            val sid = chatSessions.create("Work chat · ${w["name"]}", workId)
            activeSession = sid
            return sid
        }

        // -- AI assistant panel (separate session + provider binding) ------------
        private val assistantSessions = ChatSessions(File(filesDir, "assistant"))
        private val assistantProviders = ProviderStore(File(filesDir, "providers"),AndroidCredentialVault)
        @Volatile private var assistantSession: String? = assistantSessions.list().firstOrNull()?.id
        @Volatile private var assistantPending = false
        @Volatile private var assistantError: String? = null

        private fun assistantEnsure(): String {
            assistantSession?.let { if (assistantSessions.get(it) != null) return it }
            val sid = assistantSessions.create("AI assistant", null)
            assistantSession = sid
            return sid
        }

        @android.webkit.JavascriptInterface
        fun assistantState(): String { requireUnlocked();
            val sid=assistantSession
            val session=sid?.let { assistantSessions.get(it) }
            val page=sid?.let { assistantSessions.page(it,limit=60) } ?: ChatSessions.Page(emptyList(),0,false)
            val prov=session?.providerId
            return pageJson(page,session)
                .put("pending", assistantPending)
                .put("local_preview", if (sid != null && assistantPending) LocalGguf.preview("assistant:" + sid) else "")
                .put("local_status", LocalGguf.status())
                .put("local_busy", LocalGguf.isBusy())
                .put("error", assistantError ?: JSONObject.NULL)
                .put("provider", prov ?: JSONObject.NULL)
                .toString()
        }

        @android.webkit.JavascriptInterface
        fun assistantHistoryPage(before:Long):String { requireUnlocked();
            val sid=assistantSession ?: return pageJson(ChatSessions.Page(emptyList(),0,false),null).toString()
            return pageJson(assistantSessions.page(sid,before,60),assistantSessions.get(sid)).toString()
        }

        @android.webkit.JavascriptInterface
        fun assistantNew():Boolean { requireUnlocked();
            if(assistantPending)return false
            assistantSession=assistantSessions.create("AI assistant",null)
            assistantError=null
            return true
        }

        @android.webkit.JavascriptInterface
        @Synchronized
        fun assistantChat(text: String): Boolean { requireUnlocked();
            val msg = text.trim()
            if (msg.isEmpty() || assistantPending) return false
            val sid = assistantEnsure()
            val root = File(filesDir, "models")
            val offline = LocalGguf.offline(root)
            val provider = if (offline) null else assistantSessions.get(sid)?.providerId
                ?.let { assistantProviders.get(it) } ?: assistantProviders.active
            assistantPending = true
            assistantError = null
            Thread {
                try {
                    val history = assistantSessions.recent(sid)
                    val localRoute=offline||(provider==null&&LocalGguf.selected(root))
                    val invocation=runCatching{knowledge.invocation(msg)}
                    val profile=invocation.getOrNull()
                    val query=profile?.request?:msg
                    val command=if(!localRoute&&!KnowledgeRouting.isCommand(msg)&&!BrainMemory.isCommand(msg)&&KnowledgeRouting.privateAttachment(msg))"[LOCAL access] Select Local Only for private file excerpts. No files were sent to the provider." else archiveBrain.command(msg,"assistant",sid)?:knowledge.command(msg,null)
                        ?:invocation.exceptionOrNull()?.let{"[AGENT PROFILE] "+it.message}
                    val memory=if(command==null&&(localRoute||provider!=null)&&(profile==null||localRoute))runCatching {
                        val old=archiveBrain.context(query,"assistant",sid,online=!localRoute,crossOnline=shareOnlineRecall())
                        KnowledgeRouting.merge(old,if(localRoute)knowledge.context(query,null)else "")
                    }.onFailure { assistantError="Memory lookup: "+it.message }.getOrDefault("") else ""
                    val augmented=if(memory.isBlank())history else history+ChatMessage("memory",memory)
                    assistantSessions.append(sid, ChatMessage("user",msg,localOnly=localRoute||command!=null||profile!=null||provider==null))
                    val reply=if(command!=null)command else if(profile!=null){
                        if(!localRoute)"[AGENT PROFILE] Select Local Only and an imported GGUF to run a custom agent."
                        else LocalGguf.answer(root,profile.request,augmented,KnowledgeRouting.template(prefs.template,profile),"assistant:"+sid)
                    }else if (localRoute) {
                        LocalGguf.answer(root, msg, augmented, prefs.template, "assistant:" + sid)
                    } else if (provider != null) {
                        chatClient.complete(provider, buildList {
                            add(ChatMessage("system", prefs.template))
                            addAll(ConversationContext.history(history))
                            if(memory.isNotBlank())add(ChatMessage("user",memory))
                            add(ChatMessage("user", msg))
                        })
                    } else "[L0] Select an active GGUF or enable a cloud provider."
                    assistantSessions.append(sid, ChatMessage("assistant",reply,localOnly=localRoute||command!=null||profile!=null||provider==null))
                } catch (e: Exception) {
                    assistantError = e.message ?: e.javaClass.simpleName
                    runCatching { assistantSessions.append(sid, ChatMessage("assistant", "[AI error] " + assistantError)) }
                } catch (e: LinkageError) {
                    assistantError = "Native linkage failed: " + e.javaClass.simpleName
                } finally {
                    assistantPending = false
                }
            }.start()
            return true
        }

        @android.webkit.JavascriptInterface
        fun assistantBindProvider(pid: String) { requireUnlocked();
            val sid = assistantEnsure()
            val id = pid.ifBlank { null }?.takeIf { assistantProviders.get(it) != null }
            assistantSessions.bindProvider(sid, id)
            if (id != null) {
                assistantProviders.list().filter { it.enabled }.forEach { p ->
                    if (p.id != id) assistantProviders.save(p.copy(enabled = false))
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun assistantClear() { requireUnlocked();
            if (assistantPending) { toast("Assistant is busy; stop local inference first"); return }
            assistantSession?.let { assistantSessions.delete(it) }
            assistantSession = null
            assistantPending = false
        }

        @android.webkit.JavascriptInterface
        fun worksJson(): String { requireUnlocked();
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
        fun createWork(name: String): String { requireUnlocked();
            val id: String = worksStore.createWork(name)
            activeWork = id
            saveActiveWork(id)
            return id
        }

        @android.webkit.JavascriptInterface
        fun setActiveWork(id: String) { requireUnlocked();
            if (worksStore.works().any { (it["id"] as String) == id }) {
                activeWork = id
                saveActiveWork(id)
            }
        }

        @android.webkit.JavascriptInterface
        fun removeWork(id: String): Boolean { requireUnlocked();
            val ok: Boolean = worksStore.removeWork(id)
            if (ok && activeWork == id) {
                activeWork = worksStore.works().firstOrNull()?.let { it["id"] as String }
                saveActiveWork(activeWork)
            }
            return ok
        }

        @android.webkit.JavascriptInterface
        fun pickWorkFiles() = guarded { ui { pickWorkFiles.launch(arrayOf("*/*")) } }

        @android.webkit.JavascriptInterface
        fun pickWorkFolder() = guarded { ui { pickWorkFolder.launch(null) } }

        /** Offline inventory of a SAF folder reference; metadata only, never pretend it is OCR. */
        /** Capability report: imported GGUF is not equivalent to an executable local model. */
        @android.webkit.JavascriptInterface
        fun pickOfflinePdfOcr() = guarded { ui { pickOfflinePdf.launch(arrayOf("application/pdf")) } }

        @android.webkit.JavascriptInterface
        fun offlineOcrResultJson(): String = guarded { JSONObject()
            .put("busy", offlineOcrBusy)
            .put("text", offlineOcrResult)
            .put("page", 1)
            .toString() }

        @android.webkit.JavascriptInterface
        fun offlineCapabilityJson(): String = guarded { JSONObject()
            .put("gguf_import", modelStore.listModels().isNotEmpty())
            .put("active_model", activeModelId ?: JSONObject.NULL)
            .put("native_inference", LocalGguf.isAvailable())
            .put("offline_chat", LocalGguf.isAvailable() && LocalGguf.selected(File(filesDir, "models")))
            .put("pdf_text_extraction", false)
            .put("pdf_ocr", "single_page_latin_ocr_available")
            .put("offline_document_search", false)
            .put("next_step", "Native library available does not certify model compatibility; run an offline chat test. PDF OCR remains limited.")
            .toString() }

        @android.webkit.JavascriptInterface
        fun scanWorkFolder(fid: String): String { requireUnlocked();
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
        fun removeWorkFolder(fid: String): Boolean { requireUnlocked();
            val wid = activeWork ?: return false
            // Release persisted SAF access while the folder reference still exists.
            // Removing the reference must never delete the actual device folder.
            val exists = worksStore.folders(wid).any { it.folderId == fid }
            if (!exists) return false
            releaseFolderUri(wid, fid)
            return worksStore.removeFolder(wid, fid)
        }

        @android.webkit.JavascriptInterface
        fun removeWorkFile(fileId: String): Boolean { requireUnlocked();
            val wid = activeWork ?: return false
            return worksStore.removeFile(wid, fileId)
        }

        // -- chat (multi-session) --------------------------------------------------

        @android.webkit.JavascriptInterface
        fun sendChat(text: String, useAgent: Boolean): Boolean = guarded { runChat(text, useAgent) }

        @android.webkit.JavascriptInterface
        fun brainOnlineShared():Boolean= guarded { shareOnlineRecall() }

        @android.webkit.JavascriptInterface
        fun setBrainOnlineShared(enabled:Boolean) { requireUnlocked();
            getSharedPreferences("lola",Context.MODE_PRIVATE).edit().putBoolean("brain_online_cross",enabled).apply()
        }

        @android.webkit.JavascriptInterface
        fun stopLocal(): Boolean = guarded { LocalGguf.stop() }

        @android.webkit.JavascriptInterface
        fun newChat(title: String): String { requireUnlocked();
            val sid = chatSessions.create(title.ifBlank { "Chat " + (chatSessions.list().size + 1) }, activeWork)
            activeSession = sid
            return sid
        }

        @android.webkit.JavascriptInterface
        fun openSession(id: String): Boolean { requireUnlocked();
            val session = chatSessions.get(id) ?: return false
            activeSession = id
            activeWork = session.workId
            saveActiveWork(activeWork)
            return true
        }

        @android.webkit.JavascriptInterface
        fun renameSession(id: String, title: String): Boolean { requireUnlocked();
            runCatching { chatSessions.rename(id, title) }
            return true
        }

        @android.webkit.JavascriptInterface
        fun deleteSession(id: String): Boolean { requireUnlocked();
            if(chatPending&&pendingSession==id)return false
            val ok = chatSessions.delete(id)
            if (ok) {
                activeSession = if (activeSession == id) chatSessions.list().firstOrNull()?.id else activeSession
            }
            return ok
        }

        @android.webkit.JavascriptInterface
        fun clearChat() { requireUnlocked();
            val sid = activeSession
            if (sid != null) {
                chatSessions.clear(sid)
                val fresh = chatSessions.create("Chat", activeWork)
                activeSession = fresh
            }
            chatError = null
        }

        /** Bind the active session to a provider ("" or null = follow the
         *  globally active provider). Feature: per-chat model. */
        @android.webkit.JavascriptInterface
        fun bindProviderForSession(providerId: String): Boolean { requireUnlocked();
            val sid = activeSession ?: return false
            return runCatching {
                chatSessions.bindProvider(sid, providerId.ifBlank { null })
            }.isSuccess
        }

        /** Feature: voice chat — on-device speech recognition; the transcript
         *  is sent as a normal (L0/L7) message. Requires RECORD_AUDIO. */
        @android.webkit.JavascriptInterface
        fun startVoiceInput(): Boolean { requireUnlocked();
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
        fun stopVoiceInput() { requireUnlocked();
            voiceListening = false
            runCatching { speechRecognizer?.stopListening() }
        }

        /** Pollable voice state (drives the mic button UI). */
        // -- mini chat over apps (SYSTEM_ALERT_WINDOW overlay service) ---------
        private fun startOverlay() {
            if(AppSecurity.enabled(this@MainActivity)){toast("Disable app lock before using the external overlay");return}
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
        fun overlayToggle(): String = guarded { when {
            AppSecurity.enabled(this@MainActivity) -> { toast("External overlay is disabled while app lock is enabled");"off" }
            ChatOverlayService.isRunning() -> { stopOverlay(); "off" }
            !ChatOverlayService.canDrawOver(this@MainActivity) -> {
                openOverlaySettings(); "permission"
            }
            else -> { startOverlay(); "on" }
        } }

        @android.webkit.JavascriptInterface
        fun overlayState(): String = guarded { if (ChatOverlayService.isRunning()) "on" else "off" }

        @android.webkit.JavascriptInterface
        fun openOverlaySettings() { requireUnlocked();
            ui {
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                }
            }
        }

        @android.webkit.JavascriptInterface
        fun voiceState(): String { requireUnlocked();
            val sr = speechRecognizer
            return JSONObject().put("listening", voiceListening && sr != null)
                .put("available", sr != null).toString()
        }

        /** Feature: share chat — export the active session to the Android
         *  system share sheet (works with Telegram/WhatsApp/email, etc.). */
        @android.webkit.JavascriptInterface
        fun shareChat(): Boolean { requireUnlocked();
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
        fun copyText(text: String): Boolean { requireUnlocked();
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
        fun readFilePreview(workId: String, fileId: String): String { requireUnlocked();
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
        fun sessionsJson(): String { requireUnlocked();
            val arr = JSONArray()
            chatSessions.list().forEach { s ->
                arr.put(JSONObject().put("id", s.id).put("title", s.title)
                    .put("work_id", s.workId ?: JSONObject.NULL)
                    .put("provider_id", s.providerId ?: JSONObject.NULL)
                    .put("created_at", s.createdAt)
                    .put("messages", chatSessions.knownCount(s.id) ?: JSONObject.NULL)
                    .put("active", s.id == activeSession))
            }
            return JSONObject().put("sessions", arr)
                .put("active_session", activeSession ?: JSONObject.NULL).toString()
        }

        // -- providers ---------------------------------------------------------------

        @android.webkit.JavascriptInterface
        fun providersJson(): String { requireUnlocked();
            val arr = JSONArray()
            providerStore.list().forEach { arr.put(JSONObject(it.redacted() as Map<String, Any>)) }
            return JSONObject().put("providers", arr)
                .put("active", providerStore.active?.id ?: JSONObject.NULL).toString()
        }

        @android.webkit.JavascriptInterface
        fun localOnly(): Boolean = guarded { LocalGguf.offline(File(filesDir, "models")) }

        @android.webkit.JavascriptInterface
        fun performanceProfile(): String = guarded { LocalGguf.profile(File(filesDir, "models")).name }

        @android.webkit.JavascriptInterface
        fun setPerformanceProfile(name: String): Boolean = guarded { LocalGguf.setProfile(File(filesDir, "models"), name) }

        @android.webkit.JavascriptInterface
        fun localThreads(): Int = guarded { LocalGguf.threads(File(filesDir, "models")) }

        @android.webkit.JavascriptInterface
        fun setLocalThreads(count: Int): Boolean = guarded { LocalGguf.setThreads(File(filesDir, "models"), count) }

        @android.webkit.JavascriptInterface
        fun skillNote(role: String): String = guarded { runCatching { SkillMemory.note(File(filesDir, "models"), role) }.getOrDefault("") }

        @android.webkit.JavascriptInterface
        fun saveSkillNote(role: String, note: String): Boolean = guarded {
            runCatching { SkillMemory.save(File(filesDir, "models"), role, note); true }.getOrDefault(false) }

        @android.webkit.JavascriptInterface
        fun setLocalOnly(enabled: Boolean): Boolean { requireUnlocked();
            if (chatPending) return false
            LocalGguf.setOffline(File(filesDir, "models"), enabled)
            return true
        }

        @android.webkit.JavascriptInterface
        fun testProvider(id: String) { requireUnlocked();
            val p = providerStore.get(id) ?: return
            Thread {
                val detail = try { chatClient.diagnose(p) } catch (e: Exception) { e.message ?: "Connection failed" }
                ui { toast(detail) }
            }.start()
        }

        @android.webkit.JavascriptInterface
        fun saveProvider(json: String): Boolean { requireUnlocked();
            return try {
                val j = JSONObject(json)
                val existing = j.optString("id", "").let { if (it.isBlank()) null else providerStore.get(it) }
                    ?: providerStore.list().firstOrNull { it.baseUrl.trimEnd('/') == j.optString("base_url").trimEnd('/') && it.model == j.optString("model") }
                val p = Provider(
                    id = existing?.id ?: "p" + System.currentTimeMillis().toString(36),
                    name = j.optString("name", "provider"),
                    baseUrl = j.optString("base_url").trimEnd('/'),
                    apiKey = j.optString("api_key"),
                    model = j.optString("model"),
                    enabled = j.optBoolean("enabled", false),
                    format = j.optString("format", "openai")
                )
                providerStore.save(p)
                if (p.enabled) { disableOtherProviders(p.id); LocalGguf.setOffline(File(filesDir, "models"), false) }
                true
            } catch (e: Exception) {
                toast("Provider rejected: " + e.message)
                false
            }
        }

        @android.webkit.JavascriptInterface
        fun removeProvider(id: String): Boolean = guarded { providerStore.remove(id) }

        @android.webkit.JavascriptInterface
        fun providerEnabled(id: String): Boolean { requireUnlocked();
            val p = providerStore.get(id) ?: return false
            providerStore.save(p.copy(enabled = true))
            disableOtherProviders(id)
            LocalGguf.setOffline(File(filesDir, "models"), false)
            return true
        }

        private fun disableOtherProviders(keepId: String) {
            providerStore.list().filter { it.id != keepId && it.enabled }.forEach {
                providerStore.save(it.copy(enabled = false))
            }
        }
    }

    companion object {
        const val UI_HTML = "https://appassets.androidplatform.net/assets/index.html"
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
