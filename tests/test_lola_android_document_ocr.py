"""Pytest wrapper + synthetic-tree RED proof for the on-device OCR gate.

The gate is source-level (stdlib, 0 model calls); the Kotlin behaviour is
exercised by the JVM test DocumentOcrTest in the Android APK job. Here we
prove the gate itself: it passes on a synthetic tree that contains every
pinned string, it is RED on an empty tree, and it passes on the real tree.
"""
from __future__ import annotations

import textwrap
from pathlib import Path

from lola_android_document_ocr import run_android_document_ocr_smoke

OCR_KT = textwrap.dedent("""\
    import android.graphics.Bitmap
    import com.google.android.gms.tasks.Tasks
    import com.google.mlkit.vision.common.InputImage
    import com.google.mlkit.vision.text.TextRecognition
    import com.google.mlkit.vision.text.latin.TextRecognizerOptions
    import com.tom_roush.pdfbox.pdmodel.PDDocument
    import com.tom_roush.pdfbox.rendering.PDFRenderer
    import java.io.File
    import java.util.concurrent.TimeUnit

    interface DocumentOcr {
        fun read(file: File): String?
        fun read(bitmap: Bitmap, page: Int): String?
    }

    interface PdfPageRenderer {
        fun pageCount(file: File): Int
        fun renderPage(file: File, pageIndex: Int): Bitmap?
    }

    class AndroidPdfPageRenderer : PdfPageRenderer {
        override fun pageCount(file: File): Int =
            PDDocument.load(file).use { it.getNumberOfPages() }
        override fun renderPage(file: File, pageIndex: Int): Bitmap? =
            PDDocument.load(file).use { doc -> PDFRenderer(doc).renderImage(pageIndex, 200f) }
    }

    class AndroidMlKitDocumentOcr : DocumentOcr {
        override fun read(file: File): String? {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            return try { read(bmp, 1) } finally { bmp.recycle() }
        }
        override fun read(bitmap: Bitmap, page: Int): String? {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            return try {
                val image = InputImage.fromBitmap(bitmap, 0)
                val text = Tasks.await(recognizer.process(image), 60L, TimeUnit.SECONDS)
                val sb = StringBuilder()
                for (block in text.getTextBlocks()) {
                    for (line in block.getLines()) {
                        if (line.getText().isNotBlank()) sb.append(line.getText()).append('\n')
                    }
                }
                val result = sb.toString().trim()
                if (result.isEmpty()) null else result
            } catch (_: Exception) {
                null
            } finally {
                recognizer.close()
            }
        }
    }
""")

READER_KT = textwrap.dedent("""\
    class OfflineDocumentReader(
        private val pdfText: PdfDocumentText? = null,
        private val ocr: DocumentOcr? = null,
        private val pdfRenderer: PdfPageRenderer? = null,
    ) {
        fun read(file: Any) {
            ImportFormats.isText(ext)
            ImportFormats.isPdf(ext) -> readPdf(file)
            ImportFormats.isImage(ext) -> readImage(file)
            DocumentReadResult.OcrNeeded("image_ocr_not_yet_built")
            DocumentReadResult.OcrNeeded("ocr_no_text_found")
            DocumentReadResult.OcrNeeded("pdf_ocr_renderer_unavailable")
            pdf.extractText(file)
            readScannedPdf(file, engine)
        }
        fun readScannedPdf(file: File, engine: DocumentOcr) {
            renderer.pageCount(file)
            MAX_OCR_PAGES
            renderer.renderPage(file, i)
        }
        fun readImage(file: Any) {
        }
    }
""")

CHAT_KT = textwrap.dedent("""\
    class LolaLiveChatScreen {
        fun screen() {
            OfflineDocumentReader(AndroidPdfDocumentText(), AndroidMlKitDocumentOcr(), AndroidPdfPageRenderer())
        }
    }
""")

GRADLE = (
    'dependencies {\n'
    '    implementation("com.tom-roush:pdfbox-android:2.0.27.0")\n'
    '    // LOCAL_ONLY on-device OCR — the model ships in APK assets, no network.\n'
    '    implementation("com.google.mlkit:text-recognition:16.0.0")\n'
    '}\n'
)

OCR_TEST_KT = textwrap.dedent("""\
    class DocumentOcrTest {
        fun `scanned pdf with no text layer is ocr-d page by page`() {}
        fun `image is ocr-d when an engine is supplied`() {}
        fun `a pdf with a real text layer never hits the ocr path`() {}
    }
""")


def _synthetic_tree(root: Path) -> None:
    main = root / "android/app/src/main/java/com/msa/lola/chat"
    test = root / "android/app/src/test/java/com/msa/lola/chat"
    main.mkdir(parents=True, exist_ok=True)
    test.mkdir(parents=True, exist_ok=True)
    (main / "DocumentOcr.kt").write_text(OCR_KT, encoding="utf-8")
    (main / "DocumentReader.kt").write_text(READER_KT, encoding="utf-8")
    (main / "LolaLiveChatScreen.kt").write_text(CHAT_KT, encoding="utf-8")
    (root / "android/app/build.gradle.kts").write_text(GRADLE, encoding="utf-8")
    (test / "DocumentOcrTest.kt").write_text(OCR_TEST_KT, encoding="utf-8")


def test_gate_passes_on_synthetic_tree(tmp_path: Path) -> None:
    _synthetic_tree(tmp_path)
    r = run_android_document_ocr_smoke(tmp_path)
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"synthetic tree gate failed: {[c['check'] for c in failed]}"
    assert r["model_calls"] == 0


def test_gate_is_red_on_empty_tree(tmp_path: Path) -> None:
    r = run_android_document_ocr_smoke(tmp_path)
    assert not r["passed"]
    # every check fails on an empty tree, except the NEGATIVE
    # gradle_mlkit_local_only_comment (an absent file trivially lacks the
    # comment marker — that invariant is proven by the real-tree test instead).
    expected_ok = {"gradle_mlkit_local_only_comment"}
    for c in r["checks"]:
        if c["check"] in expected_ok:
            continue
        assert not c["ok"], f"{c['check']} should be RED on an empty tree"


def test_real_tree_passes() -> None:
    r = run_android_document_ocr_smoke()
    failed = [c for c in r["checks"] if not c["ok"]]
    assert not failed, f"real tree gate failed: {[c['check'] for c in failed]}"
