# LOLA Aigentic PR #239 — Provider-first / no-GGUF release audit (31 Oct 2026)

## Decision

**Ship the Aigentic WebView module without requiring GGUF weights.** Keep the existing legacy GGUF importer hidden behind an optional navigation path for backward compatibility. Do not delete the GGUF assets, model metadata or separate `android/` native module as part of PR #239. Do not claim that L0 deterministic observations are LLM inference.

The default execution path is:
`Main/assistant/overlay → ChatRunner admission → pinned session and Work → enabled provider policy → OpenAI-compatible HTTPS endpoint → bounded JSON response → persisted message`.
When no provider is enabled: explicitly labeled offline **L0 utilities**, with no generative model.

## Implemented changes on PR #239

1. Strict agent JSON plan parsing via the already bounded `ChatCompletionJson` reader, replacing the brace/regex parser. Supports nested args, escaped quotes, fenced JSON; limits plans to 32 source steps and executes at most six. Rejects non-string arguments.
2. Provider-first UI: setup CTA, provider navigation before legacy model store, clear disclosure that model weights are not needed, GGUF tools retained only under optional/advanced views.
3. All newly configured provider presets and blank forms are **disabled by default**; new on-save enable requests require confirmation; selecting a previously disabled global provider also asks for consent. Existing explicitly enabled providers are not silently disabled during upgrade.
4. File previews from SAF folder references or attached Work documents are bounded to **16 KiB** of input, max **4,000 characters** of displayed text, with truncation and NUL-binary indicators. Removes the previous unbounded `readBytes()` and `readText()` memory behavior.
5. Per-request Work snapshot on MainActivity's chat worker; file/folder tool lookups use the captured Work even if the UI selects another Work mid-request.
6. Provider secret files are staged in an owner-only temporary file before replacement, preserving the previous saved configuration when a stage write fails. On Android/Linux `renameTo` is used to replace the existing provider file; cross-OS semantics still require verification.
7. Per-message explicit consent is required before agent-read local Work file observations may be sent to the enabled provider for summarization. The default is local-only, including from the overlay and older send entrypoints.

## Evidence available now

- Local Kotlin standalone bounded-stream smoke: **6/6 PASS** (UTF-8, cap, binary, read-count, invalid bounds, empty stream).
- Local Kotlin standalone staged-file smoke: **5/5 PASS** (initial save, replace, owner mode, no group/other read/write, temp-file cleanup).
- Added JUnit source regressions: agent nested JSON/fenced/invalid cases, bounded file previews, staged provider reload.
- GitHub patch/source checks and PR metadata: see PR description.
- These are **isolated algorithm checks**. They do not constitute an Android Gradle unit test execution, APK compilation or device installation.

## Weaknesses deliberately NOT claimed fixed

| Priority | Residual issue | Next gate |
|---|---|---|
| P0 | Android SDK/Gradle CI jobs failed before any steps on #231. No verified APK. | Run real JVM tests, assembleDebug, apksigner/zipalign, SHA-256 and authorized device install on a free eligible builder. |
| P0 | File-content egress control is implemented, but consent/denial tests have **not** run on an Android device. | Run repository JUnit and device tests across all chat surfaces and attached-file handling. |
| P1 | Provider credentials are permission-protected but **not encrypted** at rest. | Android Keystore-backed encrypted storage, migrations and device regressions. |
| P1 | Running HTTP requests can block across surfaces and cannot be cancelled end-to-end. | Cancellable client with timeouts, explicit pending/cancelled states. |
| P1 | ChatSessions uses file logs without transactional write+fsync or crash recovery. | Atomic journal/Room, migration and recovery testing. |
| P1 | Large Work document imports can consume disk space. | Quota, size warning, cleanup on failed copy, SAF URI import policies. |
| P2 | GGUF-native inference absent in this WebView module. | Not a release blocker if provider-first is the product requirement. |

## GGUF-free architectural options

**Now, lowest maintenance:** `Aigentic UI + Kotlin tools + opt-in OpenAI-compatible API`. Requires network and user-managed provider entitlements for AI generation. L0 utilities work without network. No model binary, JNI runtime, CUDA/NNAPI driver assumptions, or on-device tokenizer required.

**Optional later:** local/intranet *OpenAI-compatible server* backed by any model runtime (GGUF not required by LOLA's protocol). Android connects over secure provider endpoint. A private LAN HTTP endpoint with no bearer credentials is supported by transport policy but exposes prompts on the LAN; use TLS where possible.

**Optional future true on-device non-GGUF:** evaluate supported weights/runtimes such as ONNX Runtime Mobile, LiteRT, MNN, or ExecuTorch in a separate branch, subject to device driver, RAM, model license, package size, benchmark and Android build proof. The current app does not embed these engines.

**Cost/privacy caution:** free API quotas and endpoint availability change; do not promise unlimited free AI. Provider prompts and permitted tool observations may leave the phone. ChatGPT subscriptions are separate from OpenAI Platform API billing.

## Preservation policy

- PR #239 remains a **draft**, do not merge/release yet.
- Original PR #230 remains open/draft/unmerged and intact until verification.
- Do not enable paid GitHub runner minutes or API usage.
- HEAD commits include `[skip ci]`; required checks may remain pending until a free builder can run them.

## File-content egress control — implementation note

- Consent travels from `Lola.sendChatWithFileConsent` to MainActivity, ChatRunner and ChatAgent; all older entrypoints default to `allowFileContentEgress=false`.
- For `read_work_file` or `read_folder_file`, unapproved observations are displayed locally but omitted from the cloud summarizer. On approval, observations are sent to the configured provider only for that message.
- JUnit test **sources** were added for both denied and approved cases; Gradle/JUnit and Android device validation remain **UNVERIFIED**.
- Prompts that users manually attach/paste to normal chat are user-authored content and may be transmitted to their enabled provider when they press Send. A separate disclosure and explicit attachment egress policy remain follow-up tasks.

## Further P0/P1 repairs — WebView and Work files (31 Oct)

**WebView bridge boundary (P0):**
- Existing HTML/SVG previews used `iframe sandbox="allow-scripts"` inside the same WebView that exposes `addJavascriptInterface(Bridge(), "Lola")`. Android exposes that bridge to *every frame*, so the preview must be inert.
- Imported HTML/SVG now uses an iframe without `allow-scripts` and with a front-of-document Content Security Policy that blocks scripts, network requests, nested frames, forms, and plugins. It only allows inline styles and data: images.
- WebView settings now disable file-origin cross-access, mixed content, automatic JavaScript windows and geolocation. The trusted application HTML still requires JavaScript.
- The actual 42,939-character inline JavaScript was syntax-parsed successfully in V8; **on-device WebView behavior and security regression still need an installed APK**.
- References: Android Developers `WebView – Native bridges` security guidance and OWASP MASTG WebView guidance.

**Work-file integrity (P1):**
- Previously `WorksStore.addFile()` discarded the original display filename after app restart, and `removeFile()` accepted names such as `meta.txt`/ `folders.json`, potentially deleting workspace metadata through the JavaScript bridge.
- New imported copies use random `f<uuid>` IDs and a `<id>.name` sidecar so original filenames persist. Deletion verifies the exact generated file-ID pattern. Failed copies remove partial files and metadata; older file IDs remain readable with ID-as-name fallback.
- Saved Work folder references now use bounded structured JSON instead of splitting the JSON document at each literal closing brace, preserving legitimate names with braces or escaped quotes.
- New JUnit **test source** covers duplicate-name copies, display-name retention, metadata-deletion rejection, and folder names with braces/quotes. **Repository JUnit execution still UNVERIFIED.**

**Executed evidence (source-level):** V8 syntax parsing of the committed inline UI script: PASS; 11/11 committed-source invariant checks PASS. These checks do not certify Android Java/Kotlin compilation or on-device security.

**Release recommendation unchanged:** draft PR #239; original PR #230 untouched; preserve optional legacy GGUF importer but do not require weights for provider-first chat; never mark APK verified without Gradle, signing/alignment, and actual installation results.


## Phone-only import / data-consistency follow-up — 31 Oct

**Implemented:**
- Selected SAF files are now copied by a dedicated, gated Work-import worker instead of on Android's UI thread. `ContentResolver` input streams flow **directly** into the Work directory; the prior cache-then-Work duplicate copy is removed. Original names come from `OpenableColumns.DISPLAY_NAME` when available.
- Work imports use a hidden `.<id>.part` staging file and a random file ID. A failed or interrupted read cleans up the partial file and filename metadata; a successful copy makes the final file visible by rename. A reserve-space check prevents consuming the last 1 MiB of storage during the copy. Process-kill cleanup of stale `.part` files remains future work.
- The picker targets the Work selected **at dispatch**. Switching to another Work during import does not silently redirect the documents. Delete Work/Work-file/folder actions reject while a chat is admitted or an import is active.
- Session and Work metadata rewrites use same-directory staging, `fsync`, and replace-by-rename instead of truncating the in-use JSON file. This reduces torn metadata reads but is **not a complete crash-recovery journal** or a guarantee of durability after filesystem power loss.
- New repository JUnit sources cover success/failure streamed Work imports, duplicate-name preservation, metadata deletion checks, simultaneous folder readers/writes, and repeated session metadata replacements.

**Executed without paid infrastructure:**
- Isolated JVM compilation of the extracted `AtomicLocalText` helper and **5/5 smoke checks passed**: Unicode creation, repeated replacement, concurrent readers, missing parent and cleanup on rename failure. `/mnt/data` smoke log is an assistant execution artifact, **not** an Android build log.
- Prior standalone preview, staging and chat-admission checks remain separate, independent evidence.
- Android Gradle/JUnit, APK build/signature/alignment and device installation remain **UNVERIFIED**.

**Verified path for phone-only build (not yet run on a device):**
- Maintained Code on the Go Android IDE: https://appdevforall.org/code-on-the-go/ . It publishes AGP compatibility covering this project's AGP 8.5.2, but that does **not** establish project build success.
- Read `app/docs/ANDROID_PHONE_ONLY_NO_PAID_BUILD_2026-10-31.md` for the project root, `testDebugUnitTest`, `assembleDebug`, verification and direct-on-phone installation steps.
- A corresponding non-closing update was posted on GitHub issue #231; root cause of hosted runner failure remains unknown.

**Release verdict: HOLD.** PR #239 remains draft, original PR #230 preserved, GGUF optional and unnecessary for provider-first chat.
