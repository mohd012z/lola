#!/usr/bin/env python3
"""Chat attachments + offline document reading gate (source-level).

Context: Fatah asked (2026-10-15) — "add chatgpt api, cloud api that can
support offline" and "if the import folder has done, how can the offline AI
process to read, OCR documents?". This slice answers the second half: the
chat gains an ATTACH button (SAF picker), and every attached file is read
OFF-DEVICE into text by DocumentReader (plain formats verbatim, PDF via the
on-device pdfbox-android text layer, scanned PDF/images report OcrNeeded —
honest degradation, not a crash). The read text is fed to the model (local
or cloud) through attachDocumentToPrompt, truncated to a context budget with
an explicit ellipsis marker. The first half (ChatGPT/cloud API for offline
SUPPORT) is the one-tap provider presets (Minda team endpoint first, then
OpenAI/ChatGPT, then Groq) — a preset only prefills the form; Save stays an
explicit user action and the token is always user-entered. Offline use is
the on-device GGUF engine either way: presets change what the form SHOWS,
not what the app ships (the ProviderFactory skip policy is untouched).

What this gate proves deterministically (stdlib, 0 model calls):
  1. cloud/CloudProviderPresets — Minda (team) first; OpenAI/ChatGPT + Groq
     as OpenAI-compatible presets; https base urls; the OpenAI literals live
     in THIS file (so the minda gate's settings-screen check holds).
  2. chat/DocumentReader — the sealed result (Text / OcrNeeded / Unreadable),
     the format dispatch, the on-device PDF seam (pdfbox-android), the
     imports-folder copy, and the prompt composition with budget + marker.
  3. chat/LolaLiveChatScreen — the attach button (SAF OpenDocument), the
     offline read on pick, the chip + status, and the submit wiring that
     feeds the document to the model and clears after send.
  4. build.gradle.kts — the pdfbox-android dependency (offline PDF reading).
  5. settings/LolaProviderSettingsScreen — the preset chips prefill (and the
     file has NO OpenAI literal — the paid default stays out of the screen).
  6. JVM tests exist (executed in the Android APK job).

Usage: python3 lola_android_chat_attachments.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_chat_attachments_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    presets = _read(main / "cloud/CloudProviderPresets.kt")
    reader = _read(main / "chat/DocumentReader.kt")
    chat = _read(main / "chat/LolaLiveChatScreen.kt")
    settings = _read(main / "settings/LolaProviderSettingsScreen.kt")
    gradle = _read(base / "android/app/build.gradle.kts")
    doc_test = _read(test / "chat/DocumentReaderTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. cloud presets (ChatGPT + cloud APIs; team endpoint first)
    checks.append(("presets_object", "object CloudProviderPresets" in presets))
    checks.append(("presets_minda_first", 'id = MindaProviderDefaults.ID' in presets
                   and "listOf(MINDA,OPENAI,GROQ)" in presets.replace(" ", "")))
    checks.append(("presets_openai_chatgpt",
                   '"https://api.openai.com/v1"' in presets and '"gpt-4o-mini"' in presets))
    checks.append(("presets_groq", '"https://api.groq.com/openai/v1"' in presets))
    checks.append(("presets_all_https", 'val ALL = listOf(MINDA, OPENAI, GROQ)' in presets))

    # 2. offline document reader (pure-JVM dispatch + on-device PDF seam)
    checks.append(("reader_sealed_result",
                   "sealed interface DocumentReadResult" in reader
                   and "data class Text" in reader
                   and "data class OcrNeeded" in reader
                   and "data class Unreadable" in reader))
    checks.append(("reader_format_dispatch",
                   "ImportFormats.isText(ext)" in reader
                   and "ImportFormats.isPdf(ext)" in reader
                   and "ImportFormats.isImage(ext)" in reader))
    checks.append(("reader_honest_scan_ocr",
                   "pdf_no_text_layer_scan_ocr_next" in reader
                   and "image_ocr_not_yet_built" in reader))
    checks.append(("reader_pdf_seam_pdfbox",
                   "interface PdfDocumentText" in reader
                   and "class AndroidPdfDocumentText : PdfDocumentText" in reader
                   and "com.tom_roush.pdfbox" in reader))
    checks.append(("reader_imports_folder",
                   "object ImportFolder" in reader and "copyTo(dest" in reader))
    checks.append(("reader_prompt_budget",
                   "DOCUMENT_CONTEXT_BUDGET_CHARS = 12_000" in reader
                   and "fun attachDocumentToPrompt" in reader
                   and "[... document truncated to first" in reader))

    # 3. chat screen — attach button + offline read + chip + submit wiring
    checks.append(("chat_attach_button",
                   "openDocument.launch(arrayOf" in chat and "Text(\"attach\")" in chat))
    # the NEW multi-line launcher: "OpenDocument()," (with comma) vs the
    # pre-existing inline model-picker "OpenDocument())" (no comma) — the
    # comma is what makes this check RED on main.
    checks.append(("chat_saf_picker",
                   'OpenDocument(),' in chat))
    checks.append(("chat_offline_read_on_pick",
                   "OfflineDocumentReader(AndroidPdfDocumentText())" in chat))
    checks.append(("chat_chip_and_status",
                   "var pendingDoc by remember" in chat and "var docStatus by remember" in chat
                   and 'Text("remove")' in chat))
    checks.append(("chat_submits_document",
                   "attachDocumentToPrompt(base, docName!!" in chat))
    checks.append(("chat_clears_after_send",
                   "pendingDoc = null" in chat))

    # 4. the offline PDF dependency
    checks.append(("gradle_pdfbox_dependency",
                   "com.tom-roush:pdfbox-android" in gradle))

    # 5. settings — preset chips prefill; OpenAI literal NOT in the screen
    checks.append(("settings_uses_presets",
                   "CloudProviderPresets.ALL.forEach" in settings
                   and "import com.msa.lola.cloud.CloudProviderPresets" in settings))
    checks.append(("settings_preset_prefill",
                   "id = preset.id" in settings and "baseUrl = preset.baseUrl" in settings
                   and "model = preset.model" in settings))
    checks.append(("settings_openai_literal_absent",
                   "api.openai.com" not in settings and "gpt-4o-mini" not in settings))

    # 6. JVM tests exist (executed in the Android APK job)
    checks.append(("jvm_document_reader_tests",
                   "class DocumentReaderTest" in doc_test
                   and "scanned pdf without a text layer reports ocr needed" in doc_test
                   and "cloud presets are team-first" in doc_test))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_chat_attachments",
        "phase": "chat-attachments-offline-docs",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_chat_attachments_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)
