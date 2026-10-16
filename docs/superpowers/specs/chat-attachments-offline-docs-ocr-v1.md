# On-device OCR for scanned documents — v1

Continuation of #221 (chat attachments + offline document reading). #221's
`DocumentReader` read plain formats verbatim and PDFs via the on-device
pdfbox-android text layer, but a **scanned image** or a **scanned PDF** (no
text layer) honestly reported `OcrNeeded` — "the next slice". This slice builds
that slice: **on-device OCR** so the offline AI can READ scanned documents.

## Answered question

> "If the import folder is done, how can the offline AI process to read, OCR
> documents?" (#221's standing focus, now completed)

Import (SAF) → off-device read → **plain: verbatim / PDF: text layer /
scanned PDF + images: on-device OCR** → text fed to the LOCAL engine as
context (12k-char budget + ellipsis marker). No network at any step; the OCR
model ships inside the APK, so a scanned photo is readable on airplane mode.

## Design (LOCAL_ONLY-first)

- **`DocumentOcr` seam** (`chat/DocumentOcr.kt`): `read(File)` / `read(Bitmap,
  page)` → `String?`. Null = honest "no readable text" (mapped to `OcrNeeded`),
  never a crash. Pure JVM-typed so the reader dispatch stays unit-testable with
  fakes, exactly like the `PdfDocumentText` seam.
- **`PdfPageRenderer` seam**: `pageCount(File)` + `renderPage(File, idx)` →
  `Bitmap?` (caller recycles). Lets the scanned-PDF branch stay JVM-testable
  without loading pdfbox rendering.
- **`AndroidMlKitDocumentOcr`**: Google ML Kit text recognition, the **BUNDLED
  (no-Play-services)** variant `com.google.mlkit:text-recognition:16.0.0` — the
  OCR model ships in the APK `assets/mlkit-google-ocr-models/`, recognition
  runs fully offline (no Play services, no network). Blocking bridge
  (`Tasks.await(task, 60s, SECONDS)`) — invoked off the main thread (the chat
  read path already runs on `Dispatchers.Default`, #222 P0-1); a timeout or
  corrupt image degrades to null → `OcrNeeded`, never ANR.
- **`AndroidPdfPageRenderer`**: pdfbox-android `PDDocument.load(file).use {
  PDFRenderer(it).renderImage(pageIndex, 200f) }` — 200 px/inch is the standard
  OCR digitization target.
- **Reader integration** (`OfflineDocumentReader`): gains optional `ocr` +
  `pdfRenderer` params (all default null). New branches:
  - image → `readImage`: engine ? OCR : `OcrNeeded("image_ocr_not_yet_built")`
    (the exact pre-slice reason — #221's tests hold when no engine is supplied).
  - scanned PDF (text layer blank) → `readScannedPdf`: render + OCR up to
    `MAX_OCR_PAGES = 20` and the 12k budget, accumulate page text; no renderer →
    `OcrNeeded("pdf_ocr_renderer_unavailable")`; OCR found nothing →
    `OcrNeeded("ocr_no_text_found")`.
  - PDF with a real text layer never touches OCR (proven by test).
- **Chat wiring** (`LolaLiveChatScreen`): the reader is now constructed with
  `OfflineDocumentReader(AndroidPdfDocumentText(), AndroidMlKitDocumentOcr(),
  AndroidPdfPageRenderer())`.

## Privacy invariants (unchanged)

LOCAL_ONLY: OCR runs on-device in the app process; the scanned image / rendered
page never leaves the device; only the extracted TEXT is fed to the local
engine as context — the same boundary as #221's text layer. No Play services,
no network, no prompt upload.

## Backward-compat

`OfflineDocumentReader(pdfText)` with `ocr == null` (and `pdfRenderer == null`)
produces byte-identical results to #221 for every input: `image_ocr_not_yet_built`,
`pdf_no_text_layer_scan_ocr_next`, `pdf_reader_unavailable` all preserved.

## API verification (against the real AARs, per verify-before-push)

- Resolved classpath (gradle `:app:dependencies`, verified): `com.google.mlkit:text-recognition:16.0.0` →
  `play-services-mlkit-text-recognition:19.0.0` +
  `play-services-mlkit-text-recognition-common:19.0.0` (API classes),
  `com.google.mlkit:vision-common:17.0.0` (`InputImage`),
  `play-services-vision-common:19.1.0`, `play-services-tasks:18.1.0`
  (`Tasks.await`), `play-services-basement:18.1.0`; the bundled model files
  (14) ship in the APK `assets/mlkit-google-ocr-models/`.
- `TextRecognition.getClient(TextRecognizerOptionsInterface)` (19.0.0 has NO
  no-arg overload — the verified 16.0.0 no-arg form does not compile here).
- `TextRecognizerOptions.DEFAULT_OPTIONS` (a `TextRecognizerOptionsInterface`).
- `TextRecognizer.process(InputImage) → Task<Text>`; `TextRecognizer : Closeable`.
- `Text.getTextBlocks() → TextBlock.getLines() → Line.getText()`.
- `InputImage.fromBitmap(Bitmap, 0)` (`com.google.mlkit:vision-common:17.0.0`).
- `Tasks.await(Task, long, TimeUnit)` (`play-services-tasks:18.1.0`).
- pdfbox-android: `PDFRenderer(PDDocument).renderImage(int, float)`,
  `PDDocument.getNumberOfPages()`.

## Evidence

- Gate RED on #221 head (`e2d2bdd`): 20/21 checks fail (1 = pinned pre-existing
  `gradle_mlkit_local_only_comment`, which #221's pdfbox comment already
  satisfies — a pinned pre-existing fact, not a bug in the gate).
- Gate GREEN on this tree: 21/21. `#221` gate (22 checks) still GREEN after the
  `chat_offline_read_on_pick` needle was relaxed to the prefix form
  `OfflineDocumentReader(AndroidPdfDocumentText(` (the co-owned call site now
  passes the OCR seams — the invariant the check protects: the reader is
  constructed with the pdf seam on pick).
- `py_compile` all `.py` OK; YAML OK; `lola.py --android-document-ocr-smoke`
  21/21; `--android-chat-attachments-smoke` 22/22; `lola_stack_verify.py`
  passes with the new `android_document_ocr` stage.
- Full pytest: **1567 passed / 21 skipped** (was 1564 on #221 head; +3 = the
  new `tests/test_lola_android_document_ocr.py` wrapper).
- JVM (local gradle 8.9, `:app:testDebugUnitTest` + `:app:assembleDebug`):
  `DocumentOcrTest` (8 tests: scanned-PDF page-by-page, multi-page accumulation,
  no-text → `ocr_no_text_found`, no-renderer → `pdf_ocr_renderer_unavailable`,
  image OCR, image no-engine → `image_ocr_not_yet_built`, image no-text,
  real-text-layer never hits OCR) + all pre-existing tests.

## Registration

- `lola_stack_verify.py`: `_MODULES` + `_android_document_ocr_ok()` +
  `android_document_ocr` stage.
- `lola.py`: `--android-document-ocr-smoke` + handler.
- `.github/workflows/toolchain-check.yml`: both path lists + compile list +
  smoke step.

## Out of scope (next)

- Camera capture (OCR of a live photo) — reuses `DocumentOcr.read(Bitmap)`.
- Multilingual / handwriting tuning beyond ML Kit's bundled defaults.
- On-device Tesseract as an ML Kit fallback (otmltesseract AAR) — only if the
  Play-free ML Kit variant ever misbehaves on a real device.

Merge = Fatah's call. Stacked on #221 (`feat/chat-attachments-offline-docs`,
head `e2d2bdd`) — lands on main the moment #221 merges.
