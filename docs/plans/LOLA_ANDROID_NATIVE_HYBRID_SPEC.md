# LOLA Android Native Hybrid (B+) — Implementation Specification

Status: APPROVED DESIGN / IMPLEMENTATION BRANCH

## Objective
Build an Android application in which LOLA remains the control plane and can operate offline with a local model, while optional external AI providers act as specialists.

## Non-negotiable architecture

Android UI -> LOLA Kernel -> Intelligence Router -> Provider interface -> Local/External engines -> Evidence/validation -> LOLA-owned memory -> Response

LOLA must remain functional when external providers or the network are unavailable.

## Provider contract
Every engine implements a common contract:
- id / displayName
- capabilities
- health
- load / unload where applicable
- generate / stream
- context limit
- estimated resource/cost metadata
- cancellation

Provider classes:
1. Local GGUF backend (llama.cpp)
2. Local MNN backend (existing AURA/MNN work)
3. OpenAI adapter
4. Generic OpenAI-compatible adapter
5. Future specialist adapters behind the same contract

External provider credentials must never be committed to the repository. Android credentials use protected runtime configuration/secure storage. Provider requests receive only task-required context.

## Local engine
Primary baseline: llama.cpp + GGUF on Android arm64-v8a.
Secondary backend: MNN via the existing AURA/MNN native work.

Models are NOT bundled into the APK. A Model Manager imports/selects models from user-accessible storage and stores the selected model in app-private storage where appropriate.

Local engine states:
UNAVAILABLE -> DISCOVERED -> VALIDATED -> LOADING -> READY -> GENERATING -> READY
with ERROR and UNLOADING transitions.

## Intelligence Router
Routing modes:
- LOCAL_ONLY
- AUTO (default)
- HYBRID
- EXTERNAL_ONLY (explicit user choice)

AUTO policy:
1. Local LOLA triage first.
2. Prefer local for privacy-sensitive, simple, offline, or low-cost tasks.
3. Escalate only when capability/confidence requirements justify it and external use is enabled.
4. Heavy tasks may dispatch specialists in parallel only when device/network policy allows.
5. All provider outputs return to LOLA for synthesis/validation.

No silent external transmission: UI must expose active provider and external-routing setting.

## Novel-first reasoning
Before external consultation for complex tasks:
RECALL -> LOCAL ANALYSIS -> HYPOTHESIS -> SELF-CRITIQUE -> CONFIDENCE GATE.
External providers are consulted after this gate when required. Their output is evidence/input, not authoritative state.

## LOLA-owned memory
Memory remains provider-independent:
- working context
- episodic memory
- semantic/knowledge memory
- evidence/provenance
- provider capability history

External responses are validated/summarized before durable storage. Raw secrets/API credentials are never stored as learning memory.

## Android resource governor
Profiles:
- ECO
- BALANCED (default)
- PERFORMANCE
- AUTO

Signals:
- available RAM / memory pressure
- thermal status
- battery/charging state
- network state
- foreground/background lifecycle
- currently loaded model

Policy examples:
- thermal pressure -> reduce inference concurrency/threads or pause heavy work
- memory pressure -> reduce context/cache and unload inactive models
- background -> stop/pause expensive generation unless explicitly required by a foreground service policy
- offline -> force local path

The application does not claim to cool hardware; it reduces workload in response to Android thermal/resource signals.

## Android application boundary
Target structure:
android/
  app/
  core-runtime/
  engine-local-gguf/
  engine-mnn/
  provider-api/
  provider-openai/
  data-memory/
  feature-chat/
  feature-models/
  feature-status/

Existing android/aura_native and android/aura_mnn_native are inputs to integration and must not be overwritten blindly.

## UI V1
Bottom navigation:
- Chat
- Work
- Models
- Status

Status surface exposes:
- routing mode
- active provider/model
- local engine state
- memory pressure
- thermal category
- network state
- generation state

Models surface supports import, validation, select, load/unload and model metadata.

## Build pipeline
Gradle Android application + Android Gradle Plugin + Kotlin/Compose + Android NDK/CMake for native inference.

CI acceptance sequence:
1. static/config validation
2. JVM/unit tests
3. native arm64-v8a build
4. assembleDebug
5. verify APK exists
6. inspect manifest/package/native libraries
7. emulator/device install
8. launch activity
9. initialize LOLA runtime
10. local-model smoke test (when CI model fixture is available)
11. offline routing test
12. provider mock/failover tests
13. lifecycle background/foreground test
14. crash/ANR regression check

Compilation alone is not GREEN.

## Security boundaries
- No provider API keys in source, assets, logs, APK resources, or GitHub commits.
- TLS for external providers.
- Explicit external-routing control.
- Minimize context sent externally.
- Sanitize provider/tool output before action execution.
- Existing LOLA action/security controls remain authoritative.

## Implementation phases
P0. Inventory current Android/native/MNN/runtime contracts and freeze integration boundaries.
P1. Create reproducible Gradle Android shell and CI assembleDebug.
P2. Define provider-api and router contracts with tests.
P3. Integrate llama.cpp/GGUF local engine and model manager.
P4. Integrate existing MNN adapter behind LocalEngine.
P5. Add LOLA runtime bridge and LOLA-owned memory boundary.
P6. Add OpenAI adapter + generic compatible provider adapter.
P7. Add AUTO/HYBRID routing, novel-first gate, validation/failover.
P8. Add resource/thermal governor and lifecycle controls.
P9. Device/emulator smoke tests, regression suite, release signing design.

## Definition of done
IMPLEMENTED + TESTED + APK BUILT + APK INSTALLED + APP LAUNCHED + LOCAL INFERENCE VERIFIED + OFFLINE VERIFIED + OPTIONAL EXTERNAL PROVIDER VERIFIED + FAILOVER VERIFIED + LIFECYCLE VERIFIED + REGRESSION CHECKED.

Until those conditions are evidenced, APK support remains RED/YELLOW rather than GREEN.
