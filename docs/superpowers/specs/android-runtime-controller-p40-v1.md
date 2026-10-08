# P40 — Android Governing Runtime Controller (thread P19A) — v1

Phase: P40 (repo numbering; the thread's **P19A** "Runtime Controller" slice).
Architecture: `docs/superpowers/specs/android-cloud-provider-injection-v1.md` (this phase builds §2 governing layer + the §5 injection seam; credentials/factory/state machine are P19B–P19D).
Base: main `8b9820e` (P39 merged).

## Goal

Make the UI a dumb host: a single **governing boundary** —
`com.msa.lola.runtime.LolaRuntimeController` — sits between the Compose UI and
every provider, owns the `IntelligenceRouter`, exposes the cloud **injection
seam** (`registerProviders`), and tracks each request as an `InferenceSession`
(requestId, mode, outcome; one heavyweight local generation at a time).
Nothing outside the controller may construct the router; cloud injection
(P19C) lands on that seam, not in `MainActivity`.

## Gap proof (RED, before)

`probe_p40_red.py` on main `8b9820e`:
```
RED — 3 gap(s):
  - com.msa.lola.runtime.LolaRuntimeController absent (no governing layer between UI and providers)
  - MainActivity hand-builds the engine/router — no composition through the controller
  - MainActivity still constructs IntelligenceRouter directly
```
Root cause (thread [1868], verified): `MainActivity.kt` built
`LolaChatBridge(IntelligenceRouter(localEngine))` — `external` stayed
`emptyList()` forever; the router was a UI-layer construction detail.

## What was built

- `android/app/src/main/java/com/msa/lola/runtime/LolaRuntimeController.kt` (128l)
  - `InferenceSession(requestId, mode, startedAtMs, finishedAtMs?, outcome, provider?)`
  - `RuntimeAnswer(session, result)`; `SessionAdmission { ADMITTED | REJECTED }`
  - controller `local: LocalEngine, externalProviders: List<AIProvider> = emptyList()`
    (fail-closed default, same behavior as before)
  - `registerProviders(providers)` — **the P19C injection seam**: atomic replace of
    a `@Volatile` provider list, blank-id rejected; router is derived per submit,
    so the next request already sees the new set
  - `submit(prompt, mode)` → `RuntimeAnswer`; session lifecycle RUNNING →
    DONE/FAILED/REJECTED; LOCAL_ONLY enforces one heavyweight local generation
    (`LOCAL_HEAVY_ALREADY_ACTIVE`)
  - `snapshot()` / `activeSession` for UI state
- `MainActivity.kt` — dumb host: `LolaRuntimeController(localEngine)` →
  `LolaChatBridge(controller)`; no more direct `IntelligenceRouter(...)`
- `chat/LolaChatBridge.kt` — same screen-facing API (`ChatBridgeState`), now over
  the controller; still never fabricates a provider result
- `android/app/src/test/java/com/msa/lola/runtime/LolaRuntimeControllerTest.kt`
  (9 tests, JVM, run by the Android APK job): routes through owned router;
  injected provider used when local unavailable; registerProviders replaces
  atomically; blank ids rejected; no-injection default stays fail-closed;
  heavyweight slot releases after completion; sessions record mode/outcome;
  failed generation marks FAILED and releases slot; blank prompt rejected
- `lola_android_runtime_controller.py` — source-level gate (stdlib, 0 model calls)
  + `tests/test_lola_android_runtime_controller.py` (4 tests)

## Gate design note (honest boundary)

The Kotlin behavior is proven by the **JVM unit tests in the Android APK CI job**
(`gradle :app:testDebugUnitTest` — same model as P37/P38, which are Kotlin-only
modules gated by that job). There is no local Android SDK here, so the Python
stack gate is source-level: it verifies the governing layer exists, owns the
router, exposes the injection seam, and that MainActivity/bridge compose through
the controller. The Android APK job's build + unit-test + emulator-smoke are
the behavioral proof; all three run on this PR (path `android/**`).

## Proof (exact, post-change)

- RED probe before / GREEN after: `probe_p40_red.py` exit 1 → 0
- toolchain-check.yml: parses; `lola_android_runtime_controller.py` in BOTH
  path lists (push + pull_request) + compile list; smoke step present
- py_compile OK (controller gate module, its test, lola.py, lola_stack_verify.py, probe)
- full pytest suite: **1436 passed** (was 1432; +4), 21 skipped
- `python lola.py --android-runtime-controller-smoke`: **passed=true**, 13/13 checks,
  model_calls=0
- `python lola.py --stack-verify`: **passed**, 60 modules / 28 stages
  (was 59/27; `lola_android_runtime_controller` module ✓, `android_runtime_controller`
  stage ✓)

## Deferred (recorded, not in this phase)

P19B SecretStore (Keystore AES-GCM) + ProviderConfigRepository (DataStore) ·
P19C ProviderFactory + real injection (the seam is in place; factory + settings
UI + brain adapter land next) · P19D provider state machine + typed results +
governed AUTO/LOCAL/HYBRID + falsification suite. Package reorganization
(`ui/`, `routing/`, `cloud/`, …) follows in the factory slice to avoid churn
this phase.

Merge = Fatah's call.
