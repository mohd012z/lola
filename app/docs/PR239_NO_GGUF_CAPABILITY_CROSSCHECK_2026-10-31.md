# PR #239 — capability cross-check without GGUF (2026-10-31)

## Verified conclusion

The \`app/\` Aigentic Android app can run with **zero GGUF files**. For generative answers it routes to a user-configured, explicitly enabled OpenAI-compatible provider, which may require internet, credentials, quota and/or billing. Without an enabled provider, the code returns labeled deterministic L0 observations and saved chat history; it **does not** run an offline generative LLM.

The optional GGUF parser and importer remain in the legacy model-store UI. They are NOT part of provider-first chat execution, and importing weights does NOT grant executable on-device L5/L6 capability. The separate \`android/\` module is a distinct runtime and is not evaluated or rebuilt by this cross-check.

## Actual Android capability matrix

| Capability | Zero GGUF + offline/no provider | Zero GGUF + enabled provider/network | Evidence and limits |
|---|---|---|---|
| App UI, chats and persistent session logs | Code-supported | Code-supported | MainActivity/WebView + ChatSessions; APK device test pending |
| Workspaces, multiple document import, SAF folder reference | Code-supported | Code-supported | WorksStore and OpenMultipleDocuments; import streams into local Work files |
| Local agent tool execution | Deterministic L0 | Deterministic tools with provider-generated planning | Exact vocabulary: status, list_models, list_works, list_sessions, read_work_file, list_folder, read_folder_file |
| Text generation | **No** | Conditional **yes**, if external provider responds | ChatRunner uses ChatClient only for enabled provider; disabled routes cannot silently fall back |
| Full offline LLM chat | **No** | N/A | No executable local inference adapter in \`app/\` |
| Native GGUF model inference | **No** | Not needed | ModelStore stores/validates only |
| Offline PDF OCR | First selected PDF page, Latin text | Same | OfflinePdfOcr uses PdfRenderer and ML Kit; not batch OCR/indexing |
| Full PDF text extraction/search | **No** | Not built in | Agent file preview limited, no PDF semantic indexing |
| File/folder inspection | Limited bounded preview | Limited bounded preview | Agent preview cap 16 KiB / 4,000 chars |
| Voice dictation/TTS | Device-dependent | Device-dependent | Android speech service and installed TTS voices may require a network |
| Floating chat overlay | Code-supported | Provider-based chat | System-alert-window and foreground-service permissions; device test pending |
| Agent file content egress | Local-only | Per-message explicit approval | Agent-read local observations are blocked from remote summarization without consent |
| Background autonomous task loop | **Not established** | **Not established** | Existing foreground chat and Work tools do not establish a scheduled autonomous research engine |

"Code-supported" means a source path exists, **not** that the Android application has passed device acceptance testing.

## Capability-envelope audit and correction

### Defects found in PR #239 before this cross-check

1. \`L5/L6\` were advertised when GGUF files were merely imported, even though the Aigentic build has no native inference adapter.
2. \`L7\` was advertised whenever Android reported \`NET_CAPABILITY_INTERNET\`, even with every provider disabled or the selected session bound to a disabled provider.
3. UI used the model-storage "active" field as the main AI status indication, conflating selected weights with runnable inference.
4. Agent status used the globally active provider even where a selected-session provider binding could prohibit it.

### Implemented correction (draft PR #239)

- \`Envelope.build\` now independently takes \`nativeInferenceReady\` (Android default false) and \`remoteProviderConfigured\` (Android default false). L5/L6 require a registered executable local adapter; L7 requires an enabled route and network.
- \`MainActivity\` passes \`nativeInferenceReady=false\` explicitly and checks the selected main chat via \`ProviderRoutingPolicy.resolve\`, including binding-based disables.
- Returned envelope JSON exposes \`local_model_count\` **only as stored-file count**, \`native_inference_ready\`, \`remote_provider_configured\`, \`remote_attempt_ready\`, and \`remote_provider_status\`.
- \`remote_provider_status=configured_unverified\` means a cloud call MAY be attempted, **not** that the provider replied. Android's internet capability is not proof of reachability; a real HTTPS request is required to verify the endpoint.
- The capability panel explicitly scopes its assessment to the selected **main chat**. Assistant/overlay provider bindings may differ. L0–L4 and L8 protocol labels should NOT be interpreted as separate runnable language models.
- The legacy GGUF store clearly says weight import/activation does not enable local inference. No source files or optional model importer were deleted.
- \`offlineCapabilityJson()\` reports deterministic local tools separately from generative AI and no longer instructs users to build llama.cpp as the required next step.

### Example expected capability states

| State | Native L5/L6 | Remote L7 | AI status |
|---|---|---|---|
| Zero GGUF, offline, no provider | Excluded | Excluded | Local L0 utilities |
| Zero GGUF, online, no enabled provider | Excluded | Excluded | Local L0 utilities |
| Zero GGUF, online, enabled allowed provider | Excluded | Attempt eligible | Configured, endpoint unverified |
| Imported GGUF, no native adapter | Excluded | Depends on provider/network | Weight stored only |
| Provider enabled, phone offline | Excluded | Excluded | Remote network unavailable |
| Selected chat bound to disabled provider | Excluded | Excluded | No silent alternate provider routing |

## Validation already executed

- GitHub source invariant check after correction: **17/17 PASS** (correct flags, selective routing, reporting, tests and UI).
- Actual inline \`index.html\` JavaScript syntax parse: **PASS**.
- Executed the actual \`refreshEnvelope\` UI function extracted from the GitHub source against **5/5** synthetic no-GGUF/provider/network scenarios: **PASS**. These were fake JSON fixtures: they test the rendering and labels, not Android network calls.
- Added/updated **13** \`EnvelopeTest\` JUnit test methods in source (zero weights, stored GGUF no adapter, online without provider, configured provider without GGUF, offline enabled provider, explicit adapter, cross-runtime protocol). **NOT EXECUTED under Gradle/JUnit**.
- No Android SDK/Gradle APK compile, signature, zipalign, live provider response, device install, OCR accuracy benchmark, or battery/latency benchmark was performed.

## Remaining weaknesses and next milestones

1. P0: run real \`./gradlew :app:testDebugUnitTest\` and \`./gradlew :app:assembleDebug\` on phone-compatible Android SDK 34 tooling or an eligible free runner; then APK signing/alignment and authorized device smoke.
2. P0: validate external provider completion with consent, a known test endpoint or a user-owned free-quota account. Do **not** claim currently live API availability from only UI configuration.
3. P1: add explicit endpoint health state (last successful completion, timestamp, provider ID) without sending paid test prompts automatically.
4. P1: local document search/OCR is not persistent or multi-page; add indexing independently of GGUF if required.
5. P1: rate limits, cancellation, secrets via Android Keystore, and crash recovery remain open.
6. P2: optional true offline generative AI without GGUF requires a separate, actually executable ONNX/LiteRT/MNN/ExecuTorch-class engine and weights; no such engine is integrated in this Aigentic branch.

**Decision:** Keep PR #239 DRAFT and original PR #230 untouched. GGUF is **optional legacy storage**, never a prerequisite to core LOLA usage or remote-provider AI. Release remains HOLD until executed Android verification passes.
