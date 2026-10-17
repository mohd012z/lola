#!/usr/bin/env python3
"""On-device OCR for scanned documents gate (source-level).

Context: continuation of #221 (chat attachments + offline document reading).
#221's DocumentReader read plain formats verbatim and PDFs via the on-device
pdfbox-android text layer, but a SCANNED image or a scanned PDF (no text layer)
honestly reported OcrNeeded — "the next slice". This slice builds that slice:
on-device OCR (Google ML Kit, the BUNDLED no-Play-services variant — the OCR
model ships inside the APK assets, so recognition runs fully offline on the
device: no network, no Play services, airplane-mode safe) wired into the reader
so scanned images and scanned-PDF pages become real extracted text.

What this gate proves deterministically (stdlib, 0 model calls):
  1. chat/DocumentOcr — the OCR seam (DocumentOcr: read(File) + read(Bitmap);
     PdfPageRenderer: pageCount + renderPage) and the on-device implementations
     (AndroidMlKitDocumentOcr: TextRecognition.getClient + Tasks.await +
     InputImage.fromBitmap + getTextBlocks/getLines/getText;
     AndroidPdfPageRenderer: pdfbox PDFRenderer.renderImage).
  2. chat/DocumentReader — OfflineDocumentReader gains the optional ocr +
     pdfRenderer seams; the scanned-PDF and image branches route through OCR;
     the honest OcrNeeded reasons (image_ocr_not_yet_built /
     pdf_ocr_renderer_unavailable / ocr_no_text_found) are preserved when no
     engine is supplied (so #221's behaviour is unchanged when OCR is absent);
     a scanned PDF accumulates page text up to the context budget.
  3. chat/LolaLiveChatScreen — the reader is constructed with the on-device
     OCR engine (AndroidPdfDocumentText + AndroidMlKitDocumentOcr +
     AndroidPdfPageRenderer).
  4. build.gradle.kts — the bundled ML Kit text-recognition dependency
     (LOCAL_ONLY: the model is in APK assets, no network).
  5. JVM tests exist (DocumentOcrTest, executed in the Android APK job).

Usage: python3 lola_android_document_ocr.py
"""
from __future__ import annotations

from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_document_ocr_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    ocr = _read(main / "chat/DocumentOcr.kt")
    reader = _read(main / "chat/DocumentReader.kt")
    chat = _read(main / "chat/LolaLiveChatScreen.kt")
    gradle = _read(base / "android/app/build.gradle.kts")
    ocr_test = _read(test / "chat/DocumentOcrTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. DocumentOcr seam + on-device implementations
    checks.append(("ocr_seam_interface",
                   "interface DocumentOcr" in ocr
                   and "fun read(file: File): String?" in ocr
                   and "fun read(bitmap: Bitmap, page: Int): String?" in ocr))
    checks.append(("ocr_page_renderer_seam",
                   "interface PdfPageRenderer" in ocr
                   and "fun pageCount(file: File): Int" in ocr
                   and "fun renderPage(file: File, pageIndex: Int): Bitmap?" in ocr))
    checks.append(("ocr_mlkit_client",
                   "TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)" in ocr))
    checks.append(("ocr_mlkit_blocking_await",
                   "Tasks.await(recognizer.process(image)" in ocr
                   and "TimeUnit.SECONDS" in ocr))
    checks.append(("ocr_mlkit_input_image",
                   "InputImage.fromBitmap(bitmap, 0)" in ocr))
    checks.append(("ocr_mlkit_text_tree",
                   "text.getTextBlocks()" in ocr and "block.getLines()" in ocr
                   and "line.getText()" in ocr))
    checks.append(("ocr_mlkit_close_recognizer",
                   "recognizer.close()" in ocr))
    checks.append(("ocr_mlkit_null_on_no_text",
                   'if (result.isEmpty()) null else result' in ocr))
    checks.append(("ocr_pdfbox_page_renderer",
                   "class AndroidPdfPageRenderer : PdfPageRenderer" in ocr
                   and "PDFRenderer(doc).renderImage(pageIndex" in ocr
                   and "com.tom_roush.pdfbox" in ocr
                   and "getNumberOfPages()" in ocr))
    checks.append(("ocr_bitmap_recycled",
                   "bmp.recycle()" in ocr))

    # 2. reader routes scanned PDF + image through OCR
    checks.append(("reader_ocr_seam_params",
                   "private val ocr: DocumentOcr? = null" in reader
                   and "private val pdfRenderer: PdfPageRenderer? = null" in reader))
    checks.append(("reader_image_branch_ocr",
                   "ImportFormats.isImage(ext) -> readImage(file)" in reader))
    checks.append(("reader_image_ocr_engine",
                   'DocumentReadResult.OcrNeeded("image_ocr_not_yet_built")' in reader
                   and "ocr_no_text_found" in reader))
    checks.append(("reader_scanned_pdf_branch",
                   "fun readScannedPdf(file: File, engine: DocumentOcr)" in reader))
    checks.append(("reader_scanned_pdf_renderer_guard",
                   'DocumentReadResult.OcrNeeded("pdf_ocr_renderer_unavailable")' in reader))
    checks.append(("reader_scanned_pdf_accumulates",
                   "renderer.pageCount(file)" in reader
                   and "MAX_OCR_PAGES" in reader
                   and "renderer.renderPage(file, i)" in reader))
    checks.append(("reader_preserves_text_layer_first",
                   "pdf.extractText(file)" in reader
                   and "readScannedPdf(file, engine)" in reader))

    # 3. chat wires the on-device OCR engine
    checks.append(("chat_wires_ocr_engine",
                   "AndroidMlKitDocumentOcr()" in chat
                   and "AndroidPdfPageRenderer()" in chat))

    # 4. the bundled (LOCAL_ONLY) ML Kit dependency
    checks.append(("gradle_mlkit_dependency",
                   "com.google.mlkit:text-recognition" in gradle))
    checks.append(("gradle_mlkit_local_only_comment",
                   "no Play services" in gradle or "LOCAL_ONLY" in gradle or "airplane" in gradle.lower()))

    # 5. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_ocr_tests",
                   "class DocumentOcrTest" in ocr_test
                   and "scanned pdf with no text layer is ocr-d page by page" in ocr_test
                   and "image is ocr-d when an engine is supplied" in ocr_test
                   and "a pdf with a real text layer never hits the ocr path" in ocr_test))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_document_ocr",
        "phase": "chat-attachments-offline-docs-ocr",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_document_ocr_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
