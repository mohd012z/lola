# P49 — Adaptive Free-Tier Routing (M2 on-device) — v1

Thread: freellmapi study (2026-10-28, vibe repo `studies/2026-10-28-freellmapi-*.md`)
→ Anam "proceed m2" (2026-10-29).

## What

Port the freellmapi router mechanisms into lola's P19 provider stack so the
Compose app's cloud fallback is ADAPTIVE against free tiers:

1. `engine/AdaptivePenalty.kt` — 429 penalty (+10, cap 100) + 90s cooldown +
   time decay (−1/60s) + success erosion (−1). (yawo/freellmapi-proxy
   server-rs `router.rs`, ported to Kotlin.)
2. `engine/QuotaGuard.kt` — 4-window (RPM/TPM/RPD/TPD) pre-network pacing,
   ~4-chars/token estimate. (tashfeenahmed/freellmapi quota engine.)
3. `engine/IntelligenceRouter.kt` — `pickExternal()` now sorts by
   (penalty, configured order) and SKIPS in-cooldown providers; the fallback
   loop paces via the per-provider guard, records penalties on typed
   failures, erodes on success. Adaptive state lives in companion-object
   registries (process lifetime) because the controller rebuilds the router
   per request (the P40 pinned `IntelligenceRouter(local, external)`
   line is untouched). The P43 contract (LOCAL-first, LOCAL_ONLY fail-closed,
   AUTO sensitivity policy, HYBRID synthesis, typed failures, P45 cancel
   propagation) is preserved line-for-line — asserted by the P43 gate, which
   reads this same file.
4. `cloud/FreeLlmPresets.kt` — the no-card free tiers from
   open-free-llm-api/awesome-freellm-apis (verified 2026-10-28): Groq
   `groq/compound`, Cerebras `llama3.1-70b`, Mistral
   `mistral-small-latest`, OpenRouter
   `nvidia/nemotron-3-ultra-550b-a55b:free`, NVIDIA NIM `z-ai/glm-5.2`,
   + Minda primary (the `MindaProviderDefaults` pattern). `quotaFor(id)` is
   the pacing table.
5. `runtime/LolaRuntimeController.kt` — `registerProviders` seeds a
   `QuotaGuard` for preset ids and FORGETS state for removed ids.
6. `settings/LolaProviderSettingsScreen.kt` — one-tap preset chips
   (fills the form; Save stays explicit — the explicit-Save invariant is
   unchanged).

## Gap (RED, demonstrated on main before the fix)

`IntelligenceRouter` (main `9f008e7`) iterated `external` in static
DataStore order — `pickExternal()` = filter by `isWorthAttempting` only, no
ordering, no cooldown, no pacing. Evidence: main's `pickExternal` body is
`external.filter { ... st.isWorthAttempting }` (no sort), and a grep of the
engine package for `penalty|cooldown|QuotaGuard` returns nothing outside
`lola_uncertainty_calibration.py` (unrelated). A provider that just 429'd is
re-attempted FIRST on the next request; a free tier's documented limits
(Groq 14k TPM etc.) are never paced client-side. New JVM tests
`AdaptiveRoutingPolicyTest` (14 cases: penalty core, quota windows, penalty
ordering, cooldown skip, cross-request adaptation, quota-before-network,
LOCAL-first invariant) + `FreeLlmPresetsTest` (6 cases: data invariants) are
RED on main (no `AdaptivePenalty`/`QuotaGuard`/`FreeLlmPresets` symbols).

## Not doing (scope)

- No Gemini-native translator: lola's free tiers are all
  OpenAI-compatible; Google is reachable by custom base URL + the existing
  provider form if ever wanted (Gemini's native format is not
  OpenAI-compatible — a translator would be a separate phase).
- No persistence of penalty state across app restarts (in-memory, by design:
  the server 429 is the second line; persistence would be a
  DataStore/SecretStore phase).
- No SSE streaming (the provider is non-streaming JSON, unchanged).
- The aigentic WebView app (PR #237 territory, `com.lola.aigentic`) is a
  different app in the same repo — untouched here.

## Evidence (GREEN — exact command output)

- `python3 lola_android_adaptive_free_tier.py` → `"passed": true` (23 checks,
  0 model calls) on the head tree; the gate's own pytest tests
  `tests/test_lola_android_adaptive_free_tier.py` 6/6 pass (real-tree pass +
  synthetic pass + static-ordering RED variant + no-quota RED variant +
  missing-presets RED variant + paid-model RED variant).
- Full pytest suite: `1573 passed, 21 skipped` (main baseline was 1567 —
  +6 = this phase's gate tests).
- Kotlin: `:app:compileDebugKotlin :app:compileDebugUnitTestKotlin
  :app:testDebugUnitTest` local gradle 8.9 run (the CI `build` job replica)
  — see the build log in the PR body (a GREEN local run proves the CI
  `build` job passes; only the emulator jobs need the runner).

## Invariants preserved (asserted, not assumed)

- P40 gate: `IntelligenceRouter(local, external)` in the controller —
  untouched (the router is still derived per request).
- P43 gate: `fun pickExternal()`, `isWorthAttempting`, the LOCAL_ONLY
  message, `catch (e: ProviderFailure)`, `classifyProviderFailure(e)` — all
  still present in `IntelligenceRouter.kt` (the gate reads the same file).
- P45: `catch (e: Cancelled) { throw e }` in the new loop.
- Privacy: LOCAL-first (local ready → cloud never attempted), LOCAL_ONLY
  fail-closed, AUTO sensitive-prompt local-preferred — byte-for-byte the P43
  policy, now feeding the adaptive loop.
