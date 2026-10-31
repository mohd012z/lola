package com.lola.litertpilot

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.method.ScrollingMovementMethod
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Isolated experiment: real .litertlm inference on the CPU.
 * This is NOT the production LOLA Aigentic app, and not a verified APK.
 * No GGUF, paid provider, bundled weight file or network permission.
 */
class PilotActivity : Activity() {
    companion object {
        private const val PICK_MODEL = 301
        private const val MODEL_NAME = "Qwen3-0.6B.litertlm"
        // Exact SHA-256 published by the litert-community/Qwen3-0.6B model card.
        private const val EXPECTED_SHA256 =
            "c5f39b4191926786c3e6668b62af4d6eb15248dfc7a5348252a9b406f33f2108"
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val dispatcher = worker.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val busy = AtomicBoolean(false)
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private lateinit var status: TextView
    private lateinit var input: EditText
    private lateinit var response: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        val title = TextView(this).apply {
            text = "LOLA Local LLM Pilot · non-GGUF"
            textSize = 21f
        }
        root.addView(title)
        status = TextView(this).apply {
            text = "Choose Qwen3-0.6B.litertlm (approx. 614 MB). No model loaded."
            textSize = 14f
            setPadding(0, 16, 0, 16)
        }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "1 · Import and verify local model"
            setOnClickListener { pickModel() }
        })
        root.addView(Button(this).apply {
            text = "2 · Initialize CPU inference"
            setOnClickListener { loadModel() }
        })
        input = EditText(this).apply {
            hint = "Ask the on-device language model"
            minLines = 2
        }
        root.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(Button(this).apply {
            text = "3 · Generate on this phone"
            setOnClickListener { generate() }
        })
        response = TextView(this).apply {
            text = "Answers will appear here after successful real model inference."
            textSize = 16f
            movementMethod = ScrollingMovementMethod()
            setPadding(0, 20, 0, 20)
        }
        root.addView(response)
        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun display(message: String) {
        runOnUiThread { if (!isDestroyed) status.text = message }
    }

    private fun pickModel() {
        if (busy.get()) { display("Model is busy. Finish the current operation."); return }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, PICK_MODEL)
    }

    @Deprecated("Android activity result callback for API 24 support")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_MODEL || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try {
                val name = contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: ""
                require(name == MODEL_NAME) {
                    "Select the official Qwen3-0.6B.litertlm model, not a GGUF or another file."
                }
                releaseModel()
                val target = File(filesDir, MODEL_NAME)
                val staged = File(filesDir, "$MODEL_NAME.part")
                val digest = MessageDigest.getInstance("SHA-256")
                try {
                    display("Importing model on the worker thread…")
                    val stream = contentResolver.openInputStream(uri)
                        ?: error("Cannot open model file")
                    stream.use { input ->
                        staged.outputStream().buffered().use { output ->
                            val buffer = ByteArray(256 * 1024)
                            var total = 0L
                            while (true) {
                                val amount = input.read(buffer)
                                if (amount < 0) break
                                if (amount == 0) continue
                                require(filesDir.usableSpace > amount + 512L * 1024 * 1024) {
                                    "Insufficient free storage; keep at least 512 MB free."
                                }
                                output.write(buffer, 0, amount)
                                digest.update(buffer, 0, amount)
                                total += amount
                                if (total % (32L * 1024 * 1024) < amount) {
                                    display("Copying local model: ${total / (1024 * 1024)} MiB")
                                }
                            }
                        }
                    }
                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                    require(actual.equals(EXPECTED_SHA256, ignoreCase = true)) {
                        "Model SHA-256 does not match published source; import refused."
                    }
                    require(staged.renameTo(target)) { "Could not finalize model import." }
                    display("Model verified; initialize CPU inference to generate real answers.")
                } finally { staged.delete() }
            } catch (e: Exception) {
                display("Import failed: ${e.message?.take(120) ?: "unknown error"}")
            } finally { busy.set(false) }
        }
    }

    private fun releaseModel() {
        // Engine and Conversation are owned by the one serial executor.
        try { conversation?.close() } finally { conversation = null }
        try { engine?.close() } finally { engine = null }
    }

    private fun loadModel() {
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try {
                releaseModel()
                val model = File(filesDir, MODEL_NAME)
                require(model.isFile && model.length() > 100_000_000) {
                    "Import the official .litertlm file first."
                }
                display("Initializing real LiteRT-LM CPU engine…")
                val created = Engine(EngineConfig(
                    modelPath = model.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = cacheDir.absolutePath
                ))
                // Do not close an engine for which initialize() throws; the
                // LiteRT-LM Android ownership contract prohibits it.
                created.initialize()
                engine = created
                conversation = created.createConversation()
                display("READY: local non-GGUF inference active. No provider API involved.")
            } catch (e: Exception) {
                display("Inference initialization failed: ${e.message?.take(120) ?: "unknown error"}")
            } finally { busy.set(false) }
        }
    }

    private fun generate() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty() || !busy.compareAndSet(false, true)) return
        scope.launch {
            try {
                val session = conversation ?: error("Load the local .litertlm model first.")
                display("Generating locally; performance depends on your phone.")
                val output = session.sendMessage(prompt).toString()
                runOnUiThread { if (!isDestroyed) response.text = output }
                display("Local model reply completed.")
            } catch (e: Exception) {
                display("Generation failed: ${e.message?.take(120) ?: "unknown error"}")
            } finally { busy.set(false) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        worker.execute {
            runCatching { releaseModel() }
            dispatcher.close()
        }
        super.onDestroy()
    }
}
