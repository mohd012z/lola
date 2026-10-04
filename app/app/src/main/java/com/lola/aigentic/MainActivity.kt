package com.lola.aigentic

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.File

/**
 * LOLA Aigentic — the portable Android runtime.
 *
 * A local WebView UI (same look as the Python mobile UI) backed by a small,
 * testable Kotlin kernel: [ModelStore] + [Gguf] (GGUF import from Android
 * storage), [Envelope] (the capability envelope for this runtime), and
 * [Preferences] (font/TTS/template/instruction/chat-style). Real Android
 * TextToSpeech drives the TTS button. Network state is read live so L7 is
 * honest.
 *
 * The GGUF picker uses the SAF OpenDocument contract (no storage permission
 * needed): the user picks a .gguf from any Android storage location, and it
 * is copied into app storage via [ModelStore].
 */
@SuppressLint("SetJavaScriptEnabled")
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var modelStore: ModelStore
    private lateinit var prefs: Preferences
    private var tts: android.speech.tts.TextToSpeech? = null
    private var pendingImport: Boolean = false

    private val pickGguf = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        importGgufFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        modelStore = ModelStore(File(filesDir, "models"))
        prefs = loadPrefs()
        initTts()
        setContentView(buildLayout())
        configureWebView()
        webView.loadUrl(UI_HTML)
    }

    private fun buildLayout(): WebView {
        webView = WebView(this)
        return webView
    }
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
        }
        webView.addJavascriptInterface(Bridge(), "Lola")
        webView.webViewClient = object : WebViewClient() {
            // keep everything local; allow the UI asset only
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
        }
    }

    // -- TTS -----------------------------------------------------------------

    private fun initTts() {
        tts = android.speech.tts.TextToSpeech(this) { status ->
            if (status == android.speech.tts.TextToSpeech.SUCCESS) tts?.language =
                java.util.Locale.getDefault()
        }
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }

    private fun speak(text: String) {
        val t = tts ?: return
        if (!prefs.ttsEnabled) return
        t.setSpeechRate(prefs.ttsRate)
        t.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "lola")
    }

    // -- SAF import ----------------------------------------------------------

    private fun importGgufFromUri(uri: Uri) {
        val work = Thread {
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    val ext = uri.lastPathSegment?.let { name ->
                        val dot = name.lastIndexOf('.')
                        if (dot >= 0) name.substring(dot) else ".gguf"
                    } ?: ".gguf"
                    val tmp = File(cacheDir, "gguf_import$ext")
                    tmp.outputStream().use { input.copyTo(it) }
                    val rec = modelStore.importModel(tmp, filename = uri.lastPathSegment ?: "model.gguf")
                    tmp.delete()
                    runOnUiThread { toast("Imported " + rec.modelId + " (" + rec.architecture + ")") }
                    refreshModelsIntoBridge()
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Import failed: " + e.message) }
            }
        }
        work.start()
    }

    // -- prefs ---------------------------------------------------------------

    private fun loadPrefs(): Preferences {
        val raw = getSharedPreferences("lola", Context.MODE_PRIVATE).getString("active", null)
        return raw?.let { runCatching { Preferences.fromJson(it) }.getOrNull() } ?: Preferences()
    }

    private fun savePrefs() {
        getSharedPreferences("lola", Context.MODE_PRIVATE).edit()
            .putString("active", prefs.toJson()).apply()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // -- bridge consumed by the WebView UI ----------------------------------

    inner class Bridge {
        @android.webkit.JavascriptInterface
        fun hasNetwork(): Boolean = isNetworkAvailable()

        @android.webkit.JavascriptInterface
        fun modelsJson(): String =
            JSONObject().put("models", modelsArray()).toString()

        @android.webkit.JavascriptInterface
        fun envelopeJson(): String =
            Envelope.build(
                runtime = Envelope.RUNTIME_ANDROID,
                models = modelsMap(),
                hasNetwork = isNetworkAvailable(),
                humanAvailable = true
            ).toJson()

        @android.webkit.JavascriptInterface
        fun prefsJson(): String = prefs.toJson()

        @android.webkit.JavascriptInterface
        fun applyPrefs(json: String): Boolean = try {
            prefs = Preferences.fromJson(json)
            savePrefs()
            applyFontSize()
            true
        } catch (e: Exception) {
            toast("Settings rejected: " + e.message)
            false
        }

        @android.webkit.JavascriptInterface
        fun speak(text: String) {
            runOnUiThread { speak(text) }
        }

        @android.webkit.JavascriptInterface
        fun pickGguf() {
            runOnUiThread {
                pickGguf.launch(arrayOf("application/octet-stream", "application/gzip", "*/*"))
            }
        }

        @android.webkit.JavascriptInterface
        fun removeModel(id: String): Boolean {
            return runCatching { modelStore.remove(id) }.getOrDefault(false)
        }
    }

    private fun modelsMap(): Map<String, Long?> =
        modelStore.listModels().associate { it.modelId to it.totalParams }

    private fun modelsArray(): org.json.JSONArray {
        val arr = org.json.JSONArray()
        for (m in modelStore.listModels()) {
            arr.put(JSONObject().apply {
                put("id", m.modelId); put("filename", m.filename)
                put("sha256", m.sha256); put("version", m.version)
                put("architecture", m.architecture); put("basename", m.basename)
                put("tensor_count", m.tensorCount)
                put("total_params", m.totalParams ?: JSONObject.NULL)
                put("context_length", m.contextLength ?: JSONObject.NULL)
                put("size_bytes", m.sizeBytes)
                put("issues", org.json.JSONArray(m.issues))
            })
        }
        return arr
    }

    private fun refreshModelsIntoBridge() { /* next WebView poll picks it up */ }

    private fun applyFontSize() {
        webView.evaluateJavascript(
            "document.documentElement.style.setProperty('--fs', '${prefs.fontSize}px');", null
        )
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    companion object {
        const val UI_HTML = "file:///android_asset/index.html"
    }
}
