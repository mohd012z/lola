"""Pytest wrapper + synthetic-tree RED proof for the chat-attachments gate.

The gate is source-level (stdlib, 0 model calls); the Kotlin behaviour is
exercised by the JVM test DocumentReaderTest in the Android APK job. Here we
prove the gate itself: it passes on a synthetic tree that contains every
pinned string, and it fails when the tree is empty (RED — nothing built yet).
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_chat_attachments import run_android_chat_attachments_smoke

PRESETS = textwrap.dedent("""\
    object CloudProviderPresets {
        val MINDA = CloudProviderPreset(id = MindaProviderDefaults.ID, label = "Minda (team)",
            baseUrl = MindaProviderDefaults.BASE_URL, model = MindaProviderDefaults.MODEL, hint = "team")
        val OPENAI = CloudProviderPreset(id = "openai", label = "OpenAI (ChatGPT)",
            baseUrl = "https://api.openai.com/v1", model = "gpt-4o-mini", hint = "cloud")
        val GROQ = CloudProviderPreset(id = "groq", label = "Groq",
            baseUrl = "https://api.groq.com/openai/v1", model = "llama-3.3-70b-versatile", hint = "cloud")
        val ALL = listOf(MINDA, OPENAI, GROQ)
    }
""")

READER = textwrap.dedent("""\
    sealed interface DocumentReadResult {
        data class Text(val text: String, val totalChars: Int, val truncated: Boolean) : DocumentReadResult
        data class OcrNeeded(val reason: String) : DocumentReadResult
        data class Unreadable(val reason: String) : DocumentReadResult
    }
    interface PdfDocumentText { fun extractText(file: java.io.File): String? }
    class AndroidPdfDocumentText : PdfDocumentText {
        override fun extractText(file: java.io.File): String? {
            com.tom_roush.pdfbox.text.PDFTextStripper().getText(file)
        }
    }
    object ImportFormats { fun isText(ext: String): Boolean = true; fun isPdf(ext: String): Boolean = true; fun isImage(ext: String): Boolean = true }
    class OfflineDocumentReader {
        fun read(f: Any) {
            ImportFormats.isText(ext)
            ImportFormats.isPdf(ext)
            ImportFormats.isImage(ext)
            "pdf_no_text_layer_scan_ocr_next"
            "image_ocr_not_yet_built"
        }
    }
    object ImportFolder { fun importFile(a: Any, b: Any) { f.copyTo(dest) } }
    const val DOCUMENT_CONTEXT_BUDGET_CHARS = 12_000
    fun attachDocumentToPrompt(p: String, n: String, t: String): String {
        "[... document truncated to first"
    }
""")

CHAT = textwrap.dedent("""\
    class LolaLiveChatScreen {
        fun screen() {
            openDocument.launch(arrayOf("/*"))
            Text("attach")
            rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            { uri -> }
            OfflineDocumentReader(AndroidPdfDocumentText())
            var pendingDoc by remember
            var docStatus by remember
            Text("remove")
            attachDocumentToPrompt(base, docName!!, docText)
            pendingDoc = null
        }
    }
""")

SETTINGS = textwrap.dedent("""\
    import com.msa.lola.cloud.CloudProviderPresets
    class LolaProviderSettingsScreen {
        fun screen() {
            CloudProviderPresets.ALL.forEach { }
            id = preset.id
            baseUrl = preset.baseUrl
            model = preset.model
        }
    }
""")

GRADLE = 'dependencies {\n    implementation("com.tom-roush:pdfbox-android:2.0.27.0")\n}\n'

DOC_TEST = textwrap.dedent("""\
    class DocumentReaderTest {
        fun `scanned pdf without a text layer reports ocr needed not a crash`() {}
        fun `cloud presets are team-first and openai lives in the presets file`() {}
    }
""")


def _synthetic_tree(root: Path) -> None:
    main = root / "android/app/src/main/java/com/msa/lola"
    test = root / "android/app/src/test/java/com/msa/lola"
    for d in (main / "cloud", main / "chat", main / "settings", test / "chat"):
        d.mkdir(parents=True, exist_ok=True)
    (main / "cloud" / "CloudProviderPresets.kt").write_text(PRESETS, encoding="utf-8")
    (main / "chat" / "DocumentReader.kt").write_text(READER, encoding="utf-8")
    (main / "chat" / "LolaLiveChatScreen.kt").write_text(CHAT, encoding="utf-8")
    (main / "settings" / "LolaProviderSettingsScreen.kt").write_text(SETTINGS, encoding="utf-8")
    (root / "android/app/build.gradle.kts").write_text(GRADLE, encoding="utf-8")
    (test / "chat" / "DocumentReaderTest.kt").write_text(DOC_TEST, encoding="utf-8")


def test_gate_passes_on_synthetic_tree(tmp_path: Path) -> None:
    _synthetic_tree(tmp_path)
    r = run_android_chat_attachments_smoke(tmp_path)
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {[(c['check'],) for c in failed]}"
    assert r["model_calls"] == 0


def test_gate_is_red_on_empty_tree(tmp_path: Path) -> None:
    r = run_android_chat_attachments_smoke(tmp_path)
    assert not r["passed"]
    # every check fails on an empty tree, except the NEGATIVE
    # settings_openai_literal_absent (an absent file trivially lacks the
    # literal — that invariant is proven by the real-tree test instead).
    expected_ok = {"settings_openai_literal_absent"}
    for c in r["checks"]:
        if c["check"] in expected_ok:
            continue
        assert not c["ok"], f"{c['check']} should be RED on an empty tree"


def test_real_tree_passes() -> None:
    r = run_android_chat_attachments_smoke()
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {[c['check'] for c in failed]}"
