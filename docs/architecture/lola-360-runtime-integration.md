# LOLA 360° Runtime Integration — implementation and verification guide

## Goal
Use one governing Android runtime for local GGUF, configured cloud engines and tool-using agents. Every request gets deterministic task state, privacy-safe diagnostic events and an independent output/evidence check. The UI exposes these statuses without raw prompts or tool arguments.

## Architecture boundaries
- **User experience:** `LolaLiveChatScreen` → `LolaChatBridge`. UI does not construct routers or AI providers.
- **Execution authority:** `LolaRuntimeController` owns sessions, task cancellation, provider injection, routing and the new monitor. It remains the only composition root for `IntelligenceRouter`.
- **Engines:** `GgufLocalEngine` invokes blocking native generation; `OpenAiCompatibleProvider` uses cancellation-aware HTTPS. The bridge dispatches interactive generation off the UI thread.
- **Agents/tools:** `BrainToolAgent` → `ToolCallAgent` → `LolaToolRegistry`. `local_answer` now receives the task's cancellation token; tool arguments are not placed in UI progress events.
- **Observer:** `TaskExecutionMonitor` + `TaskEventJournal`, bounded event metadata only, task IDs/stages/status/time/component.
- **Inspector:** `ResultInspector` rejects blank output and HOLDS output requiring evidence when none is independently verified. This is a **basic deterministic gate**, not a factual truth detector.
- **Recovery:** `ProviderRecoveryPolicy` stores cooldowns across runtime requests, distinguishes rate limit, network/server/timeout, auth/configuration and cancellation. HTTP `Retry-After` is parsed and bounded. It does **not** schedule automatic repeat requests.
- **Guardrails:** existing `PrivacyClassifier` enforces local preference in AUTO when the local engine is down. `LOCAL_ONLY` denies cloud fallback. Agent mode may send prompts and tool results to the selected cloud provider; do not treat Agent as private by default.

## Mapping to the seven-layer conceptual reference image
| Reference layer | Code foundation | Further work |
|---|---|---|
| Perception | Existing OCR/document subsystems, chat input | Unify file/image/voice ingestion with per-page provenance |
| Reasoning | `BrainOrchestrator`, `IntelligenceRouter` | Unified plan format and evaluation of reasoning outputs |
| Core LLM | GGUF local + cloud provider adapters | Device-model benchmark, native interrupt support |
| Memory | Bounded `ConversationMemory` | Persistent project/session-scoped Room store and retrieval |
| Tool agent | `BrainToolAgent`, registry | Approved document/code/report tools, permission gates |
| Safety | Privacy classifier, LOCAL_ONLY and cancellation | Centralized tool/file/cloud permission prompts |
| Personalization | Not confirmed as unified subsystem | Explicit preference store and per-project controls |

Observer, Inspector and Recovery are cross-cutting operational services, not a claim of parity with ChatGPT's internals.

## Current in-app UX
1. Select or restore the local GGUF model; its real readiness still depends on native loading.
2. Choose `LOCAL_ONLY`, `AUTO`, or `HYBRID`. If Agent is on, it supersedes mode chips and MAY use the cloud.
3. Run a request and, if needed, press Stop. The tool loop will stop between operations and pass cancellation to local GGUF; blocking JNI cannot guarantee immediate mid-token interruption.
4. Open **Diagnostics** to see the most recent task state transitions. Only sanitized metadata appears.
5. Read **Output inspection** separately from the generated answer. `HOLD/EVIDENCE_MISSING` means a source-backed claim has not been independently verified. `ACCEPT` here means the basic gate passed, **not** that statements are proven factual.

## End-to-end execution
`USER_INPUT -> RUNTIME(begin) -> ROUTER/AGENT -> TOOLS -> INSPECT -> RUNTIME(finish) -> UI`

Observer metadata is recorded at begin/admission/run/inspection/finish. The inspector does not accept provider IDs or model self-confidence as verified evidence. Cancellation and failure terminate the task without certifying the output.

## Test acceptance
- Build: `cd android && ./gradlew :app:assembleDebug`
- JVM: `cd android && ./gradlew :app:testDebugUnitTest`
- Static checks: `cd android && ./gradlew :app:lintDebug`
- Exercise local inference, AUTO cloud fallback, HYBRID cancellation, agent tool cancellation, HTTP 429/Retry-After, and a true Android device Stop interaction.
- Confirm task traces omit prompt content, file contents, tool arguments and credentials.
- Verify that offline mode performs no outbound request.
- Review emulator tests and APK installation manually before merging.

## Remaining implementation work (explicitly NOT covered by this PR)
- Android Room persistence for sessions/project memory and an indexed document library.
- WorkManager for user-approved durable file indexing and network-constrained sync.
- True OCR, document and coding agent integration into the Android tool registry.
- Independent citation/page verification and compiler/test provenance.
- Model-native mid-generation interruption, memory/thermal profiling.
- Shared session management for floating AI bubble and multi-chat.
- Complete camera, voice, image and multimodal perception integration.
- User-facing permissions dashboard, personalization and project access boundaries.
- End-to-end device and performance benchmarks.

## Rollback
This work stays on a draft PR until Android CI and device validation succeed. A revert of the PR restores the preceding runtime without database migration because this stage adds no persistent schema.
