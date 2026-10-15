# Chat attachments + offline document reading + cloud presets (v1)

Status: implemented (PR pending — the "attachments on chat / offline doc read / cloud API" slice)
Trigger: Fatah (2026-10-15): "add chatgpt api, cloud api that can use to support
offline" + "if the import folder has done, how the offline ai can process to
read, OCR document etc" + "check how to add attachment files on chat, ai
assistant and ai chat bubble".

## The two halves

1. **Cloud APIs (ChatGPT + friends) — one-tap presets.**
   `cloud/CloudProviderPresets.kt` — Minda (team, first), OpenAI/ChatGPT,
   Groq. All OpenAI-compatible, so the existing ProviderFactory transport
   handles them with no per-preset code. A preset PREFILLS the form; **Save
   stays an explicit user action** and the token is always user-entered —
   the ProviderFactory skip policy (no enabled config + non-blank token =>
   no cloud provider is injected) is untouched, so a misconfigured install
   still degrades to local. The OpenAI literals live in the presets file,
   NOT the settings screen, so the minda gate's "paid default removed from
   prefill" check holds. "Supports offline" = the on-device GGUF engine is
   ALWAYS the fallback/offline path; presets change what the form shows,
   not what the app ships.

2. **Offline document reading (the import-folder answer).**
   The chat gains an **attach** button (SAF `OpenDocument` picker). On pick,
   the file is read OFF-DEVICE by `DocumentReader` into text:
   - plain text / md / json / code -> verbatim
   - PDF (text layer) -> on-device extraction via **pdfbox-android**
     (`com.tom-roush:pdfbox-android:2.0.27.0`, Apache-2.0, pure-JVM AAR,
     resolves from Maven Central — no network at read time)
   - scanned PDF / image -> `OcrNeeded` (honest: OCR is the NEXT slice —
     a ~10MB ML Kit/Tesseract model dep that needs a device to validate;
     the `PdfDocumentText`/`DocumentReader` seam is what makes it a drop-in)
   - unsupported / corrupt / empty -> `Unreadable(reason)` (degrade, never
     crash — P8)
   The read text is fed to the model (local OR cloud, per the active routing)
   via `attachDocumentToPrompt`, truncated to a 12k-char context budget with
   an explicit ellipsis marker (P6: the model is told it did not see the
   whole file when it didn't). On send, the document goes INTO the prompt;
   the chip + status clear. This is the offline AI reading a document:
   import -> read on-device -> model answers about it, LOCAL_ONLY, no
   network, no prompt uploaded to the cloud.

## Privacy invariants (unchanged)
- LOCAL_ONLY / LocalPreferred: the document read is pure file I/O; the
  composed prompt routes through the existing IntelligenceRouter, so a
  LOCAL_ONLY prompt still never leaves the device even with an attachment.
- No new network surface: pdfbox is an AAR (no runtime fetch), the picker is
  SAF (no storage permission, no URI leak — copied to the app cache).

## Files
- NEW `cloud/CloudProviderPresets.kt` — the 3 presets (Minda/OpenAI/Groq).
- NEW `chat/DocumentReader.kt` — sealed result + dispatch + pdfbox seam +
  imports folder + prompt composition + SAF uri->File helper.
- EDIT `chat/LolaLiveChatScreen.kt` — attach button, offline read on pick,
  chip + status, submit wiring (document into prompt, clear after send).
- EDIT `settings/LolaProviderSettingsScreen.kt` — preset chips (prefill).
- EDIT `android/app/build.gradle.kts` — pdfbox-android dependency.
- NEW `chat/DocumentReaderTest.kt` (JVM, 9 tests) — dispatch, honest
  scan-OCR, budget/truncation, import-folder copy, presets team-first.
- NEW `lola_android_chat_attachments.py` — 22 source checks (0 model calls).
- NEW `tests/test_lola_android_chat_attachments.py` — gate pass/fail proof.
- REG `lola.py` (`--android-chat-attachments-smoke`),
  `lola_stack_verify.py` (`_MODULES`), `toolchain-check.yml`
  (both path lists + compile list + smoke step).

## Next slice (designed, not built)
- **OCR**: ML Kit text-recognition (or otmltesseract) behind `PdfDocumentText`
  for scanned PDFs + a direct image path -> flip `OcrNeeded` to `Text`.
- **Persistent imports folder**: a real document import FOLDER does not exist
  yet (main's `AndroidModelLoader.importAndLoad` imports GGUF MODELS, not
  documents — do not conflate). Slice: `imports/` under filesDir + a
  "Documents" page that lists imported files and re-attaches them without
  re-picking; each file gets the same offline read path as this slice's
  attach button.
- **Multi-attach**: N chips instead of one pendingDoc.

## AAR gotcha (measured, cost one CI round)
pdfbox-android 2.0.27.0 repackages its classes under `com.tom_roush.pdfbox`
(NOT `org.apache.pdfbox`) — verified from the AAR's classes.jar with javap:
`PDDocument.load(File)`, `PDFTextStripper.getText(PDDocument)`,
`PDDocument implements Closeable`.

## Evidence
- PDF read path proven locally: real pdfbox 2.0.27 round-trip on a generated
  PDF (text in == text out, `PAGES=1`, `HAS=42: true`).
- Gate RED on `origin/main` archive: 1/22 (only the negative
  `settings_openai_literal_absent` — an absent file trivially lacks the
  literal; that invariant is proven by the real-tree test).
- Gate GREEN on working tree: 22/22.
- pdfbox-android 2.0.27.0 AAR resolves from Maven Central (HTTP 200).
- `DocumentReaderTest` (9) rides the Android APK job's unit-test step.
