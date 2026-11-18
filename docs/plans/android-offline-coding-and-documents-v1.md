# LOLA offline-first coding and document intelligence — implementation plan

Status: DESIGN / NOT IMPLEMENTED. Target: one installable Android APK; preserve existing apps until migration verified.

## Source-grounded gaps (15 October 2026)

- Two Android applications: `android/app` (com.msa.lola, Compose, native CMake/GGUF) and `app/app` (com.lola.aigentic, WebView, Work, ML Kit OCR). Successful build of one does not verify the other.
- `app/app/src/main/java/com/lola/aigentic/MainActivity.kt` invokes `OfflinePdfOcr.scan(this, uri, 1)` only for the first PDF page.
- `OfflinePdfOcr.kt` renders one page and uses Latin ML Kit text recognition; no proven multipage queue or resumable index.
- `LOLA_STATUS.md` labels V3 M1–M8 RED, including SQLite/FTS workspace, mobile integration and end-to-end verification.
- `android/app` has a GGUF model loader, but model imported != verified token generation while disconnected.

## Required architecture

Android shell (one application ID) -> SAF import -> per-format parser/OCR -> document IR -> durable SQLite FTS5 index -> retrieval with file/page/line provenance -> local GGUF inference -> citation-bearing chat answer. Code workspace uses same index plus scoped tools (read, search, diff, patch, lint, test) behind approval gates. External AI is optional and never silently receives private files.

## Delivery milestones

1. M0 APK matrix: identify which workflow builds each app; publish APK package ID, ABI, features, SHA256, minSDK, model/runtime and test report.
2. M1 Offline PDF: all-page scan via bounded worker; page count, per-page status, cancellation, resume, hash-based deduplication; preserve page numbers. Use bundled/offline-available OCR model; fail explicitly if missing.
3. M2 Format adapters: TXT/MD/JSON/CSV/HTML, PDF, DOCX, XLSX, PPTX and images. Detect unsupported/encrypted files, file size and zip bombs; enforce parsing limits. Images, tables and diagrams require separate extraction paths; no claims of full semantic understanding without evidence.
4. M3 Local retrieval: SQLite FTS5 page/chunk index; stable URI/document IDs, permission persistence, content hash, index schema version, transactional publication, stale-index detection, clickable source page.
5. M4 GGUF RAG: local model ready/loaded/generated checks, context budgeting, cited evidence pack, explicit unknown when unsupported. No cloud fallback in LOCAL_ONLY.
6. M5 Offline code agent: local repository/workspace import; file tree, symbols, ripgrep-like search, AST where available; bounded plan -> patch -> diff -> test -> review -> accept. Never execute generated code without user approval and sandboxing; protect secrets and prohibit writes outside granted workspace.
7. M6 Optional cloud consultation: only when online, user approves exact question and files/snippets; redact secrets; show provider, cost/token estimate if available, provenance, response comparison; offline queue does not auto-send.
8. M7 End-to-end: airplane mode, reboot, corrupted PDF, large file, cancellation, 100+ page OCR, low RAM, battery, thermal, GGUF answer, code patch/diff/rollback, external-provider denial, and no-network assertion.

## Agent escalation protocol

Local-first: retrieve repository evidence -> formulate hypothesis -> local model proposes patch -> deterministic lint/test -> one bounded repair attempt -> if still blocked mark NEEDS_EXTERNAL_REVIEW and ask user permission. External AI must be an explicit action with preview and redaction; no automatic network request, no provider substitution in LOCAL_ONLY. Re-run tests locally and keep final human approval for write/commit/push.

## Release gate

All CI workflows green on exact commit; both unit and instrumented tests where applicable; APK install and airplane-mode acceptance on actual device; document and code provenance; no private-data leakage. Keep PR draft until these gates are met.
