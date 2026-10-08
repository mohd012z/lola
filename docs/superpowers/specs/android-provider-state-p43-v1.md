# P43 — Android Provider State Machine + Typed Results (thread P19D) — v1

Phase: P43 (repo numbering; the thread's **P19D** "provider state machine + typed
results + falsification" slice). Architecture:
`docs/superpowers/specs/android-cloud-provider-injection-v1.md` §4 (state machine,
typed results, invariants) + §9 (falsification tests required before production
GREEN). Stacks on **P42** (#177) ← **P41** (#175) ← **P40** (#174).

## What P19D closes

P42 made a configured provider *answer* — but it reported `health() = ready=true`
**before it had ever been verified** (the §4 "lie"), and crashed with raw
`check()`/`error()` on any non-2xx / bad response. P43 replaces both:

- **A real state machine** — a provider is only `READY` after a genuine successful
  round-trip; "configured" is never reported ready.
- **Typed results** — `ProviderFailure` (AuthenticationFailure / RateLimited /
  Timeout / NetworkUnavailable / ServerFailure / InvalidResponse / Cancelled /
  NoProvider) replaces the crashes, and the router/controller act on the KIND.
- **A router policy** — attempt-based selection, LOCAL_ONLY privacy, 401 → no retry.

## The state machine (architecture §4)

```
UNCONFIGURED ─config saved─► CONFIGURED ─connect ok─► REACHABLE ─auth ok─► AUTHENTICATED ─success─► READY
   ▲/DISABLED ◄user off        │/MISCONFIGURED ◄bad scheme/format          │/AUTH_FAILED ◄401
   │                          │/NETWORK_UNAVAILABLE ◄no link               │/RATE_LIMITED ◄429
   └──────────────────────────┴── TIMEOUT / SERVER_ERROR ◄transient (any)──┘
```

`ProviderState` (engine/ProviderState.kt):
- `isReady` — **only** `READY`. (fixes the lie)
- `isReachable` — `REACHABLE | AUTHENTICATED | READY`.
- `isWorthAttempting` — everything EXCEPT `UNCONFIGURED | DISABLED | MISCONFIGURED |
  AUTH_FAILED`. This is the **401 → no retry** rule: a bad-token provider is not
  re-attempted; transient states (TIMEOUT/SERVER_ERROR/RATE_LIMITED/NETWORK_UNAVAILABLE)
  ARE retried because they may recover.
- `nextStateFor(id, from, kind)` — the single failure→state mapping (transient keeps
  reachability, auth/misconfig clear it).
- `classifyProviderFailure(cause)` — maps a raw exception to a typed failure by shape.

## Files (under android/app/src)

| File | Δ | Role |
|------|---|------|
| `engine/ProviderState.kt` | **new** | The `ProviderState` enum + `isReady/isReachable/isTerminalConfig/isWorthAttempting`, sealed `FailureKind` + `ProviderFailure`, `nextStateFor`, `classifyProviderFailure`. |
| `engine/OpenAiCompatibleProvider.kt` | changed | Tracks `@Volatile state` (starts `CONFIGURED`); honest `health()` = `state.isReady` (no more constant-true); on 200 → `AUTHENTICATED` → `READY`; on 401/403 → `AUTH_FAILED`, 429 → `RATE_LIMITED`, 5xx → `SERVER_ERROR`, bad JSON/shape → `MISCONFIGURED`, transport timeout/connect/unknown-host → `Timeout`/`NetworkUnavailable`. `generate()` throws typed `ProviderFailure` + `transition(kind)`, never a raw `check()`/`error()`. |
| `engine/IntelligenceRouter.kt` | changed | `pickExternal()` (attempt-based via `isWorthAttempting`); LOCAL_ONLY **never** touches external (privacy) and throws `NoProviderAvailable` if local is down; AUTO when local is down attempts each candidate, catches `ProviderFailure`, moves on; HYBRID advisory failure degrades to single-source. |
| `runtime/LolaRuntimeController.kt` | changed | Catches `ProviderFailure` → session outcome = `FAILED_<KIND>` (`NoProvider` stays `"FAILED"` for P40 compat), rethrows. |
| `test/.../engine/ProviderStateFalsificationTest.kt` | **new** | The §9 falsification suite (8 tests, JVM, real provider + real router + counting transport). |
| `test/.../cloud/ProviderFactoryTest.kt` | changed | 401 test now asserts `AuthenticationFailure` (typed), not `IllegalStateException`. |

Plus: `lola_android_provider_state.py` (source gate, 27 checks, 0 model calls),
`tests/test_lola_android_provider_state.py` (5 tests), `probe_p43_red.py`,
triple-registration in `lola.py` / `toolchain-check.yml` / `lola_stack_verify.py`.

## Falsification suite (the §9 invariants, proven, not asserted)

- `local_only_never_calls_external_when_local_ready` — LOCAL_ONLY + local ready ⇒
  **0** outbound cloud posts (privacy; the §9 "outbound counter = 0" invariant at the
  unit level; the network-spy version is instrumentation).
- `configured_provider_is_not_ready_until_verified` — fresh provider is `CONFIGURED`
  and `health().ready == false`; only after a real 200 does it become `READY`.
- `auto_local_down_attempts_configured_provider` — the injected provider is *attempted*
  (not skipped) on explicit cloud-fallback and serves the answer.
- `timeout_surfaces_typed_failure_not_crash` — timeout ⇒ `Timeout`, state `TIMEOUT`,
  reachable-but-not-ready, no `check()` crash.
- `auth_failed_sets_provider_state` — 401 ⇒ `AuthenticationFailure`, state `AUTH_FAILED`,
  reachability cleared.
- `rate_limited_sets_provider_state` — 429 ⇒ `RateLimited`, state `RATE_LIMITED`.
- `auth_failed_provider_is_not_reattempted` — **401 → no retry**: after a 401 the
  provider is not picked again (0 new posts) and the router reports `NoProvider`.
- `no_provider_is_a_controlled_error_not_a_crash` — local down + nothing configured ⇒
  typed `NoProviderAvailable`, not a raw error().

## Proof chain (measured, 2026-10-08)

- **Python:** full suite **1449 passed, 21 skipped** (1444 + 5). `probe_p43_red.py`
  GREEN. P40/P41/P42 gates still green (no regression).
- **Source gate:** 27/27 checks, `model_calls: 0`.
- **Triple-registration:** `lola.py --android-provider-state-smoke`;
  `toolchain-check.yml` (both `on.push.paths` + `on.pull_request.paths` + compile list
  + smoke step); `lola_stack_verify.py` (`_MODULES` + `_android_provider_state_ok` +
  stages dict) → **63 modules / 31 stages**.
- **Kotlin:** the 8 falsification tests + updated factory/engine tests run in the
  **Android APK** CI job. No new production workflow (no observer update needed).
- **CI result (final head `4d01cab`): all green** — Android APK (compile, 112+ unit
  tests incl. the 8 P43 falsifications + the updated engine/provider tests, then
  the emulator install/launch/relaunch smoke), Toolchain, Code Doctor all pass.
  5 compile/test fixes landed during CI (each verified against the gate before push):
  1. `ProviderFailure.kind` made a real `val` (not `abstract`); 2. import
  `FailureKind` in the controller; 3. `CountingTransport` made `inner` (okJson scope)
  + a suspend-aware `assertThrowsSuspend` (JUnit's `assertThrows` lambda is
  non-suspend); 4. that helper on pure JDK `Class.isInstance` (Kotlin 2.0 has no
  `KClass.isSubclassOf`); 5. 3 pre-existing engine tests updated to the new contract
  (typed `NoProviderAvailable`/`AuthenticationFailure`, attempt-based selection).

## Honest boundaries (measured / estimated / stated)

- **Measured:** every §9 falsification at the JVM level (real provider + real router,
  counting transport) — privacy (0 outbound), configured-not-ready, typed timeout/auth/
  rate, 401-no-retry, controlled no-provider. State-machine transition table.
- **Stated (instrumentation slice, not yet run):** the §9 **network-spy** proof
  (a live `LOCAL_ONLY` + configured+authenticated cloud on a real device making 0
  outbound requests) and `strings`/logcat "no API key in the APK" scan — these need a
  physical device and are the P19E / physical-device slice.
- **Backward compatibility:** `ProviderHealth` shape is unchanged (ready + detail), so
  no other caller regressed. The router still exposes the same `generate(request, mode)`
  signature; only the internals + failure types changed. `NoProvider` keeps the P40
  `"FAILED"` session outcome so P40's controller tests pass unmodified.
- **Not in this phase:** P19E+ cancellation propagation to the transport, the AUTO
  privacy classifier (sensitive-prompt → local-preferred), and 500 "limited retry"
  backoff timers (the state is tracked; the retry *schedule* is P19E+).
