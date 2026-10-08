# P44 — Android AUTO Privacy Classifier (thread P19E / architecture §3.4) — v1

Phase: P44 (repo numbering; the **§3.4 privacy classifier** that the architecture's
P19D exit-proof lists, honestly deferred in P43). Architecture:
`docs/superpowers/specs/android-cloud-provider-injection-v1.md` §3.4 (the policy) +
§9.4 (the falsification). Stacks on **P43** (#178) ← **P42** (#177) ← **P41** (#175)
← **P40** (#174).

## What P44 closes

A local-first AI must decide, **deterministically and without any cloud call**,
whether a prompt is sensitive enough to keep local. Before P44, AUTO with local
down always fell back to cloud — even for a prompt like "my medical diagnosis" or
"my api_key is …". P44 is that classifier + its router integration.

> **§3.4:** *Deterministic sensitivity classifier (no AI magic in v1): local file
> contents, device paths, credential-shaped strings, private documents, local DB
> contents → local-preferred (CEE → GGUF → cloud only if all local unavailable).
> Everything else → normal AUTO. The classifier categories are data-driven (a list
> of rules), reviewable in source.*

## Design (the two non-negotiables, made concrete)

1. **When local is available, a sensitive prompt is served local-first** — the
   classifier is a no-op (local already won), and 0 cloud posts are made.
2. **When local is down, a sensitive prompt is NOT silently uploaded.** §9.4 is
   absolute ("never silently uploaded"), so AUTO + local-down + SENSITIVE is a
   **controlled `LocalPreferred` outcome** (reasons surfaced to the UI → Send-to-cloud
   / Retry). A **NORMAL** prompt keeps the normal AUTO cloud-fallback.
   `LOCAL_ONLY` still returns **before** the classifier (it's a network-DENY policy,
   not a preference).

## Files (under android/app/src)

| File | Δ | Role |
|------|---|------|
| `privacy/PrivacyClassifier.kt` | **new** | `PrivacySensitivity` (Normal / Sensitive(reasons)); `PrivacyRule` (id + regex); `PrivacyClassifier.classify()` / `matchedRules()`; `defaultRules()` = 8 data-driven rules (credential-api-key, credential-password, device-path, local-db, local-file, private-medical, private-financial, private-identity). Pure JVM, no Android. |
| `engine/ProviderState.kt` | changed | `LocalPreferred(reasons)` — a controlled, **non-provider** outcome (the "all local unavailable" result, never a crash, never a silent upload). |
| `engine/IntelligenceRouter.kt` | changed | 4th ctor param `privacyClassifier` (default = real, so local-first is on by default; injectable for tests). Local-down + not-LOCAL_ONLY: classify the prompt; SENSITIVE → `LocalPreferred`, NORMAL → fall through to the cloud-fallback. |
| `test/.../privacy/PrivacyClassifierTest.kt` | **new** | 9 JVM tests: 5 rule categories (credential / device-path / private-doc / local-db / normal) + 3 router-integration (sensitive+local-down = 0 cloud posts, normal+local-down = cloud fallback, local-ready serves sensitive local-first). |

Plus: `lola_android_privacy_classifier.py` (source gate, 12 checks, 0 model calls),
`tests/test_lola_android_privacy_classifier.py` (5 tests), `probe_p44_red.py`,
triple-registration in `lola.py` / `toolchain-check.yml` / `lola_stack_verify.py`.

## Why a new `privacy` package

The classifier is used by `engine.IntelligenceRouter`; keeping it in `cloud/` would
create an `engine → cloud` dependency alongside the existing `cloud → engine` one
(a cycle). A leaf `com.msa.lola.privacy` package avoids the cycle and states that
this is a cross-cutting **policy**, not a provider.

## Proof chain (measured, 2026-10-08)

- **Regexes validated locally** (Python `re` mirror): 8/8 sensitive examples flag,
  **0 false positives** on normal prompts — including every prompt used by the
  existing P40/P42/P43 router tests ("hi", "hello", "what is twice 21", …), so no
  existing routing test regresses.
- **Python:** full suite **1454 passed, 21 skipped** (1449 + 5). `probe_p44_red.py`
  GREEN. P40/P41/P42/P43 gates still green.
- **Source gate:** 12/12 checks, `model_calls: 0`.
- **Triple-registration:** `lola.py --privacy-classifier-smoke`;
  `toolchain-check.yml` (both path lists + compile + step); `lola_stack_verify.py`
  → **64 modules / 32 stages**.
## CI evidence (measured, 2026-10-08)

- **Round 1 RED** — `compileDebugUnitTestKotlin`: `Unresolved reference 'answer'` — the
  `Cloud` test fake's ctor param `answer` needed `val` to become a property (same
  Kotlin ctor-param pitfall as P43's `up`). Fixed.
- **Round 2 RED** — `device_path_is_sensitive` runtime failure: the original device-path
  regex required a **trailing slash** after `/Users/<name>` and `/home/<name>` and the
  `C:\Users\` literal was over-escaped. Rewrote with a lookahead
  `(?=\\|\\s|$)` and correct `C:\\Users\\` escaping. Re-verified **27/27** classifier
  prompts (all 8 rule categories + all normal prompts) against the exact on-disk regex
  before the push.
- **Round 3** — Android **build (compile + 100 unit tests) PASS**; the app launched and
  was asserted alive on the emulator (no `FATAL EXCEPTION`). Two separate
  **emulator-infrastructure flakes** (both on the `runtime-smoke` job only, never on
  build) — not app regressions:
  - teardown race: `adb shell input keyevent 82 → Broken pipe (32)` / `adb emu kill`
    exit-224 (emulator had already booted + the app was already asserted alive).
  - boot timeout: the `adb getprop sys.boot_completed` poll returned exit 1 repeatedly
    (the emulator did not finish booting on a slow runner).
  - **re-run of the smoke job requested**; the deterministic proof (unit tests + regex
    verification + source gate) is independent of the emulator.


## Honest boundaries (measured / estimated / stated)

- **Measured:** the deterministic rule set (all §3.4 categories), the reason
  reporting, and the router integration (sensitive-never-uploads, normal-falls-back,
  local-ready-local-first) at the JVM level.
- **Stated (P19J / physical-device slice):** the classifier is a v1 heuristic —
  regex rules are reviewable and extendable, but a novel sensitive phrasing not in
  the ruleset is Normal. The architecture defers claim-level/semantic sensitivity
  to a later upgrade; that is not claimed here. Default-sensitive categories ship
  **enabled-by-default** (architecture §11.3 recommendation).
- **Not in this phase:** the UI's Send-to-cloud / Retry override affordances
  (the `LocalPreferred` message carries the reasons; the settings/override UX is a
  P19J concern), and cancellation (P19E-lifecycle).
