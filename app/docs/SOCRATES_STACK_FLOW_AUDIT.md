# LOLA Aigentic — SOCRATES Stack & Flow Audit
Date: 2026-10-29
Scope: isolated branch `fix/pr230-chatrunner-concurrency-20261029`; preserve PR #230 draft/unmerged and zero paid-runner/API changes.

**Evidence rule:** A committed source patch is not a passing test; imported GGUF metadata is not local inference; a signed APK is not proof of successful installation.

## SOCRATES review method
This is a project-specific **S**cope → **O**bservations → **C**ounterexamples → **R**isks → **A**lternatives → **T**ests → **E**vidence → **S**hip-gate checklist, not a claim about any formal SOCRATES framework.

### S — Scope and architecture
- UI: Android Kotlin/Java + static HTML/CSS/JS inside WebView; bridge is `Lola` from `MainActivity.Bridge`.
- Core: `ChatRunner`, `ChatClient`, `ChatAgent`, `ProviderRoutingPolicy`, `ProviderEditPolicy`, `ProviderStore`, `ChatSessions`, `WorksStore`.
- GGUF: metadata parser, import and model listing; **NO embedded llama.cpp/JNI inference runtime** at this point.
- Devices: Android API 24+; target/compile SDK 34; Java target 17; Kotlin 1.9.24; AGP 8.5.2 and Gradle 8.7; JUnit 4.13.2.
- Native: overlay foreground service; Storage Access Framework file/folder references; TTS, voice recognition, ML Kit OCR features.
- Network: `ChatClient` uses configured HTTP endpoints and OpenAI-like JSON chat completions. API credentials are stored in app-private provider files, with OS owner-only file mode and `allowBackup=false` in the manifest.
- Packaging: Gradle debug APK, apksigner, zipalign, SHA-256; optional actual ADB install and basic MainActivity launch. GitHub-hosted runner has historically failed before steps.

### O — Observed flow
```text
WebView send / voice transcript ───────> MainActivity.runChat ─┐
Floating system overlay ───────────────> ChatOverlayService ─┼─> ChatRunner
Independent assistant panel ──────────> Bridge.assistantChat ┘
  -> process-local execution lock -> session/provider binding policy
  -> collect prior history -> append exactly one user message
  -> IF explicitly enabled provider:
       ChatClient.complete -> configured endpoint -> provider response
     ELSE:
       honest deterministic L0 response (NOT a local LLM)
  -> optional ChatAgent with constrained tools/evidence
  -> append one assistant response -> UI polls history/status
```
The separate entry points use **distinct ChatRunner instances** with a process-local global execution lock. This serializes execution within one Android process; it is not a durable multi-process scheduler.

### C — Counterexamples considered / patches on branch
1. Main WebView originally duplicated chat logic and bypassed the hardened ChatRunner. **Now delegates to ChatRunner**.
2. Overlay originally appended a user line before ChatRunner appended it again. **Removed pre-append**.
3. Assistant originally appended a user message and then sent that same message twice in provider prompt history. **Now uses ChatRunner with history captured before append**.
4. Agent/provider exceptions could echo sensitive upstream details. **Sanitized in ChatRunner**.
5. HTTP errors could expose provider response bodies or redirect prompts to another host. **Sanitized in ChatClient; automatic redirects disabled**.
6. Two independently constructed runners could overlap work on a shared log. **Process-wide fair lock added**.
7. Build script could skip SHA-256 validation if tool missing, and confused compiled APK with device-installed APK. **Made checksum mandatory; optional ADB install + package-manager + activity-launch smoke gates added**.

**Caveats:** source code is committed but Android Gradle tests and physical APK install remain unverified. Busy main-chat submissions may still be rejected rather than queued. If app process is killed while responding, a partial session may remain.

### R — Risks and severity
| Severity | Risk | Mitigation / evidence needed |
|---|---|---|
| P0 | Android tests/build never executed | SDK-equipped Gradle build; JUnit XML + APK hash |
| P0 | UI/overlay regression from recent refactor | instrumented smoke across WebView, voice, overlay, assistant |
| P1 | No offline GGUF inference engine | integrate pin-revision llama.cpp JNI and test on arm64 hardware |
| P1 | Provider and network privacy | explicit cloud consent, TLS for internet providers, URL validation, redirect handling |
| P1 | Prompt/log durability | move from newline-flattened text log to versioned structured messages with migration |
| P1 | Shared lock only in-process; queue/cancel absent | bounded dispatcher with submit result, cancellation and lifecycle-safe queue |
| P2 | Regex parsing of external JSON | structured JSON parser + tests for Unicode/escaped strings/tool responses |
| P2 | Model performance/thermal pressure | 3B–4B Q4 on device test; 4096 initial context, device-dependent RAM gate |

### A — Alternatives and recommendation
1. **P0 first:** retain Kotlin/WebView; keep existing OpenAI-compatible ChatClient; run tests/build. Do not migrate to Compose/React or redesign UI before verified APK.
2. **Local inference:** follow upstream `ggml-org/llama.cpp/examples/llama.android` as JNI reference, use NDK+CMake with pinned upstream commit and license review. Use a narrow `LocalInferenceAdapter` interface; expose model loaded, context, tokens/sec, temperature, cancel, OOM/thermal status. Never label GGUF file import as execution.
3. **Hybrid policy:** `LOCAL_ONLY`, `CONFIGURED_REMOTE_ONLY`, `AUTO_WITH_EXPLICIT_CLOUD_CONSENT`. Explicit per-session provider binding always wins; disabled provider never silently reroutes. Do not infer provider cost-free from branding.
4. **Routing:** local loaded+healthy first (if policy permits); if unavailable, remote request only with enabled provider and an opt-in setting for data transfer. Never silently retry requests across billable endpoints or 401/403 errors. Return a visible failure reason.
5. **Storage:** keep app-private files for current release; later introduce Room/SQLite for atomic history and audit metadata, avoiding main-thread I/O.

### T — Required tests
- JVM: concurrent submission on one runner; two UI runner instances on same session; sanitized agent/provider errors; disabled/removed session binding; history one user+one assistant per request; HTTP 4xx body not logged.
- JVM/fake HTTP: 200 content, 401, 429, 500, malformed JSON, redirect, timeout, Unicode/newline response; assert no token in logs.
- Android integration: WebView send, assistant send, overlay send, concurrent main+overlay, voice result, session switch while pending, provider disable during request, app background/resume.
- Native (later): GGUF load+unload, context 4096, stream cancellation, OOM/thermal, battery, offline airplane mode and no outbound network.
- Build: JUnit, assembleDebug, aapt, apksigner verify, zipalign -c, mandatory SHA-256 verification, and device install + launch smoke.

### E — Evidence inventory
- Patches committed on isolated repair branch; GitHub connector verified commit SHAs.
- Previous runner diagnostic `39033749417` reported no executed steps and no available logs. Its root cause remains UNKNOWN; do not equate with failed compilation.
- Current execution container has Java/Kotlin but lacks Android SDK, Gradle, apksigner, zipalign and adb; **no new Android test or APK has been verified**.
- Project build: `cd app && bash build-local-apk.sh`; actual device install: `LOLA_VERIFY_INSTALL=1 bash build-local-apk.sh` on a host with an authorized ADB device.
- Official references: https://developer.android.com/build/releases/agp-8-5-0-release-notes and https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md

### S — Release/ship decision
**HOLD** until all P0 tests execute, real APK signature/alignment/checksum pass, Android installation and smoke pass. Keep PR #230 draft and unmerged. Do not change GitHub billing, run paid builders, or activate paid API calls. Follow up with a tested cherry-pick or reviewed PR only after evidence is available.

## 2026-10-29 continuation — source changes and observed execution
- Main/UI/assistant/overlay session-mutation guards: commits 56d1d492, 477de304, 1cf32065, eb08bc5a. These guard known UI transitions when chat is active. They are not a fully transactional process-wide session store; a narrow race may remain at scheduling boundaries. A durable bounded dispatcher with atomic session transactions is still recommended.
- Transport fix: commit 86b21a84. Client now handles existing /v1 base paths correctly and restricts unencrypted HTTP to literal local/private hosts without bearer keys. Public HTTP and local HTTP with credentials are rejected before socket open. This may require users with token-protected local HTTP servers to migrate to HTTPS.
- New in-repository URL/transport regression tests: commit 3a44451e. Process-wide request activity checks: commit acd35881.
- Standalone JVM **copied-logic** smoke tests executed under JDK 21/Kotlin 1.9.0 with lightweight stubs: ChatRunner 7/7 PASS, transport policy 11/11 PASS. These tests are NOT the Gradle/JUnit suite and do NOT prove Android source integration or runtime behavior. An isolated Kotlin build can miss Android-specific type/import/config errors.
- GitHub PR #230 inspected on 2026-10-29: open, draft, unmerged. No billing or runner settings changed.
- Verified environment blocker remains: no Android SDK, Gradle, apksigner, zipalign or adb; no APK and no on-device smoke verified. Keep HOLD.

### Next P0 sequence
1. Run `./gradlew :app:testDebugUnitTest --no-daemon` on an SDK-enabled environment; capture JUnit XML and exit code. Repair any newly discovered Kotlin or Android compatibility failures.
2. Run `bash app/build-local-apk.sh` from repository root (or `cd app && bash build-local-apk.sh`) with `ANDROID_HOME` installed; capture apksigner, zipalign, checksum evidence.
3. Verify debug APK install + launch on authorized Android phone, then test WebView, overlay, assistant, provider disable, session changes, and background/resume transitions.
4. Reconcile repair branch into PR #230 for review without merging or changing billing.

