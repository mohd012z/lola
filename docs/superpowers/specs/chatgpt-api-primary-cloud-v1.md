# ChatGPT API as a PRIMARY cloud provider — v1

Anam (2026-10-17, "please add chatgpt api").

## FACTS (audit of the as-built state before touching anything)

- The OpenAI (ChatGPT) preset **already existed** (`cloud/CloudProviderPresets.kt`,
  attachments slice): `id="openai"`, `https://api.openai.com/v1`, `gpt-4o-mini`,
  surfaced as a preset chip in `settings/LolaProviderSettingsScreen.kt` with
  Test connection + Save.
- The transport is real: `engine/OpenAiCompatibleProvider.kt` —
  `POST {baseUrl}/chat/completions`, `Authorization: Bearer`, org.json payload,
  state machine (CONFIGURED→READY / AUTH_FAILED / RATE_LIMITED / …), P45
  cancellation on the socket.
- Injection is live: `MainActivity` → `LolaCloudInjector.injectNow` on startup +
  on every config change; `ProviderFactory` is fail-closed (enabled + token +
  https).
- **The gap (why a saved ChatGPT key was decorative):**
  1. Routing was `LOCAL_ONLY / AUTO / HYBRID`. AUTO is LOCAL-FIRST — the
     on-device GGUF answers whenever it is loaded; ChatGPT only as fallback.
  2. Provider ORDER was `enabledConfigs()`'s DataStore iteration order —
     ALPHABETICAL (groq, minda, openai) — so "team first" (the preset display
     order) was silently lost, and any cloud-first choice would have been a
     coin flip.

## DECISION (advised, Anam chose option 1)

CLOUD answers **on the user's terms** — one explicit routing choice — plus an
explicit provider priority so "which cloud" is never a coin flip.

## Changes

1. **`engine/IntelligenceRouter.kt`** — `RoutingMode` gains `CLOUD` (appended
   last — the enum is referenced by name only). The CLOUD branch runs BEFORE
   the local-first path:
   - external candidates (priority order, from the injected list) are tried
     in order; a Stop (`Cancelled`) propagates (P45 — never a failover);
   - all cloud fail + local ready → local answers with an HONEST marker:
     text prefixed `[cloud down → answered on-device]`,
     `evidenceState="SINGLE_SOURCE"`, `needsRecheck=true`;
   - all cloud fail + local down → the last typed `ProviderFailure`;
   - no providers → `NoProviderAvailable("Cloud mode: no provider configured
     — set a key in Provider")` — never a fake answer;
   - **no `LocalPreferred` privacy gate in CLOUD** — picking CLOUD is the
     consent to upload; AUTO's gate stays AUTO-only (verified by gate).
   - Existing modes byte-identical: LOCAL_ONLY/AUTO/HYBRID paths untouched
     (the branch returns inside its `if`).
2. **`data/ProviderConfigRepository.kt`** — `ProviderConfig.priority: Int = 100`
   (lower = first; appended-last + defaulted, so positional callers keep
   meaning). Persisted as `provider.<id>.priority` (intPreferencesKey),
   default 100 on read, removed on delete. `enabledConfigs()` now returns
   `sortedWith(compareBy({ it.priority }, { it.id }))` — deterministic, never
   store order. This fixes the AUTO-fallback order too (same list).
3. **`cloud/CloudProviderPresets.kt`** — presets carry an explicit priority:
   Minda(team)=1, OpenAI=2, Groq=3 (the documented "team first" intent, now
   machine-order, not just display order). A preset prefills it like
   baseUrl/model — Save stays explicit, a preset never implies a decision.
4. **`settings/LolaProviderSettingsScreen.kt`** — Priority field
   (`priorityText`, number keyboard, blank/invalid → 100), wired into Test
   connection + Save; Load (from the configured list) restores it; the
   configured rows show `p<n>`; the preset row is now
   `horizontalScroll` (3 presets overflowed a phone). No OpenAI literals
   added to this file (the Minda gate pins their absence here).
5. **JVM tests** (run in the Android APK job):
   - `IntelligenceRouterTest`: `cloudAnswersFromCloudEvenWhenLocalIsReady`,
     `cloudFallsBackToHealthyLocalWithHonestMarker`,
     `cloudWithBothDownThrowsTypedNoProvider`,
     `cloudWithNothingConfiguredThrowsHonestError`,
     `cloudTriesProvidersInGivenOrder` (skip-failed-first, no reorder).
   - `ProviderConfigRepositoryTest`: `priority_roundTripsAndOrdersEnabledConfigs`
     (save openai=2, groq=3, minda=1 → order minda,openai,groq; default-100
     sorts last), `priority_removedOnDelete`.
6. **Gate** `lola_android_chatgpt_api.py` (21 checks) + wrapper
   `tests/test_lola_android_chatgpt_api.py`; triple-registered
   (`lola.py --android-chatgpt-api-smoke`, `lola_stack_verify.py`
   `_MODULES`/`_android_chatgpt_api_ok`/stage, `toolchain-check.yml` 4 points).

## Invariants held

- LOCAL_ONLY unchanged (network-DENY). AUTO's LocalPreferred gate unchanged
  (AUTO-only). CEE first-local-tier unchanged (LOCAL_ONLY path). Agent mode
  unchanged (uses the priority-ordered first provider — now deterministic).
- Token stays in the Keystore SecretStore; the new `priority` is public config.
- No OpenAI literal in the settings screen (Minda gate `settings_openai_default_removed`).
- Byte-identical behavior for any user who never touches CLOUD/priority:
  AUTO/HYBRID/LOCAL_ONLY flows unchanged; default priority 100 only affects
  order among UNPRIORITIZED providers (tie-break by id — still deterministic).

## Evidence

- RED on base (`git stash`): 2/21 (19 checks fail — the meaningful set;
  2 pinned pre-existing facts: `cloud_has_no_privacy_gate` vacuous on empty
  segment + `auto_privacy_gate_intact`).
- GREEN on tree: **21/21**.
- JVM: 5 new router + 2 new repository tests — in `:app:testDebugUnitTest`.
- Full proof chain (pytest / gates / APK) in the commit report.

Merge = Fatah's call. Stacked on #228 (→ #221).
