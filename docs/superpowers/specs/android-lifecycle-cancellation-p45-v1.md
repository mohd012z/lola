# P45 — Android Lifecycle + Cancellation Hardening (thread P19E / §6 §9) — v1

Phase: P45 (repo numbering; the **P19E lifecycle + cancellation** slice the
architecture deferred after P19D). Architecture:
`docs/superpowers/specs/android-cloud-provider-injection-v1.md` §6 (runtime
controller + request lifecycle) and §9 (Lifecycle + Concurrency falsification).
Lands on the fresh main HEAD after the P40–P44 stack merge (`b881180`).

## What P45 closes

P40 introduced the session record and the heavyweight admission slot, but a
request in flight could not be *stopped*: `generate()` had no cancellation
channel, the transport was a synchronous `HttpURLConnection` nobody could abort,
a model switch could not cancel the generation it superseded, and closing the
screen could not cancel an in-flight session. §6/§9 (thread P19E) is exactly
that gap:

> "Cancellation: 'Stop' propagates to the transport (connection abort) and to
> the session state; a response arriving after cancellation/screen-close updates
> nothing (no stale state)." — §6
>
> "Stop mid-generation → transport aborted, session CANCELLED; model switch
> mid-generation → old session cancelled cleanly." — §9 Concurrency

## Design (one token, one owner, one abort path)

- **`engine/Cancellation`** — a plain JVM token (no Android, no coroutines):
  `cancel()` is idempotent and fires registered `onDone` callbacks exactly once;
  a token that is *already* cancelled delivers to late registrants immediately.
  That last property is what makes the stale-response case safe: a transport
  that registers its abort callback after the Stop has happened aborts itself
  before returning.
- **Transport seam** — `ProviderTransport` gets a second member
  `post4(url, headers, body, cancellation)`: the 3-arg SAM is preserved (the
  interface default for `post4` just calls `post`), so every existing fake and
  lambda compiles unchanged. The real `UrlConnectionTransport` overrides `post4` —
  registering a `connection.disconnect()` teardown on the token and checking
  `cancelled` at each I/O boundary, throwing `CancellationException` if a Stop
  won the race. (Android's `HttpURLConnection` has no `abort()` — a desktop-JDK
  method absent from android.jar; `disconnect()` is the platform way to interrupt
  an active request.) The provider calls `post4`.
- **Provider mapping** — `OpenAiCompatibleProvider` maps
  `CancellationException` → the already-existing typed `Cancelled` failure.
  `nextStateFor(Cancelled) = from` (P43): a Stop does NOT move the provider's
  reachability state — the *session* becomes CANCELLED, not the provider.
- **Router propagation** — `generate(request, mode, cancellation)`; a `Cancelled`
  is **not** a provider to fail over — it propagates out of the candidate loop
  (Stop means Stop, even with two cloud providers configured).
- **Controller ownership** — one token per request, created in `submit()`;
  `stopCurrent()` (the Stop button) and `cancelAll()` (screen dispose) cancel it;
  the session outcome is `CANCELLED` (distinct from `FAILED` — the user stopped
  it, nothing broke); `activeSession`/`activeToken` clear in `finally` with an
  identity guard, so a late completion of a *superseded* session cannot clear
  the *new* session's active state (the no-stale-state guarantee at the
  controller level).
- **Model switch** — `AndroidModelLoader` takes an `onModelSwitch` callback
  (wired in `MainActivity` to `controller.stopCurrent()`); `importAndLoad` fires
  it **before** loading the new model, so the superseded generation reports
  CANCELLED and no response can race the model swap.
- **UI** — the Send button becomes a Stop button while generating; a
  `stopRequested` flag makes a late completion lossy in the right direction
  (Stopped wins over a stale Ready/Failed); `DisposableEffect { onDispose {
  bridge.cancelAll() } }` cancels every in-flight session on screen close and
  (rotation = activity recreate) — the §6 "screen-close updates nothing" case.

## Files

| File | Δ | Role |
|------|---|------|
| `engine/Cancellation.kt` | **new** | the token (idempotent `cancel()`, `onDone`, `NONE`) |
| `engine/AIProvider.kt` | changed | `generate(request, cancellation = Cancellation.NONE)` — default keeps callers source-compatible |
| `engine/OpenAiCompatibleProvider.kt` | changed | two-member `ProviderTransport` (3-arg SAM preserved + `post4` with the token; interface default → `post`), tears down the live connection on cancel (`disconnect()` — Android's `HttpURLConnection` has no `abort()`), `CancellationException → Cancelled` |
| `engine/GgufLocalEngine.kt` | changed | token-aware `generate` (cancel-before = clean cancel; cancel-after native = CANCELLED, not DONE) |
| `engine/IntelligenceRouter.kt` | changed | threads the token; `Cancelled` propagates (no fail-over on Stop) |
| `runtime/LolaRuntimeController.kt` | changed | per-request token, `stopCurrent()`, `cancelAll()`, `CANCELLED` outcome, identity-guarded active-session clearing |
| `model/AndroidModelLoader.kt` | changed | `onModelSwitch` hook, fired before the new model loads |
| `chat/LolaChatBridge.kt` | changed | `stopCurrent()` / `cancelAll()`, `ChatBridgeState.Stopped` |
| `chat/LolaLiveChatScreen.kt` | changed | Stop button (Send/Stop toggle), `stopRequested` stale guard, `DisposableEffect` cancelAll |
| `MainActivity.kt` | changed | wires `onModelSwitch = { controller.stopCurrent() }` |
| `test/.../runtime/LolaLifecycleCancellationTest.kt` | **new** | 9 JVM tests: token idempotency/late-registrant/NONE; **stop aborts the transport**; CANCELLED outcome; stale-safe active clearing; `cancelAll`; uncancelled requests unaffected (0 aborts); LOCAL_ONLY cancel; **model switch fires the hook exactly once** (Robolectric content resolver + fake GGUF magic header) |

Plus: `lola_android_lifecycle_cancellation.py` (source gate, 25 checks, 0 model
calls), `tests/test_lola_android_lifecycle_cancellation.py` (6 tests),
`probe_p45_red.py`, triple-registration.

## Scope decision (honest)

§9 Lifecycle lists rotation / background-foreground / kill-relaunch / network-drop.
Kill-relaunch (config+secret survive, provider starts CONFIGURED not READY) was
**already proven in P43** (state is per-process; the falsification suite asserts
CONFIGURED ≠ READY). Network-drop-mid-request lands in the same state machine
P43 built (Timeout → no stale state update) and needs no new P45 code. P45 adds
the missing **cancellation** machinery (§6's explicit P19E scope) — token,
transport abort, Stop/Stop-current/model-switch/screen-close wiring, and the
`CANCELLED` session outcome. What is NOT claimed: interruption of a blocking
native GGUF token loop mid-inference (the `GgufNativeBridge.generate` call is
atomic from Kotlin's side; the guarantee is that a cancelled generation is
*reported* CANCELLED, not DONE — a true mid-token interrupt is P19I's
physical-device territory).

## Proof chain (measured, 2026-10-08)

- **Python:** full suite **1473 passed, 21 skipped** (1467 + 6).
  `probe_p45_red.py` GREEN. P40–P44 gates still green.
- **Source gate:** 25/25 checks, `model_calls: 0`.
- **Triple-registration:** `lola.py --android-lifecycle-cancellation-smoke`;
  `toolchain-check.yml` (both path lists + compile + step); `lola_stack_verify.py`
  → **65 modules / 33 stages**.
- **Kotlin:** the 9 lifecycle tests run in the **Android APK** CI job; the 10
  pre-existing `generate` overrides across 6 test files were updated to the
  token-aware signature (defaults added so every existing call site compiles).
- Robolectric API verified against the actual 4.14.1 `shadows-framework` jar
  (`registerInputStream(Uri, InputStream)`), not guessed.

## CI evidence (measured, 2026-10-08)

- **Round 1 RED** — `compileDebugKotlin`: `An overriding function is not allowed
  to specify default values for its parameters` — the bulk fix had added
  `= Cancellation.NONE` to `override` functions; Kotlin allows defaults only on
  the interface declaration. Stripped from all 13 overrides; kept on the two
  interface declarations (`AIProvider.generate`, `IntelligenceRouter.generate`).
- **Round 2 RED** — `Unresolved reference 'abort'` on `connection.abort()`:
  Android's `java.net.HttpURLConnection` has no `abort()` (desktop-JDK method
  absent from android.jar). Replaced with `connection.disconnect()` — the
  platform way to interrupt an active request (also terminates the in-flight
  request on Android). The JVM test observes the *token's* onDone hook firing
  (transport aborted), so the proof is method-agnostic.
- **Round 3 RED** — two test-compile errors: (a) `loadModel { …; return true }`
  block-body needed an explicit `: Boolean` (K2 "not a subtype" inference);
  (b) `registerInputStream` is an INSTANCE method on the Robolectric shadow,
  not static — corrected to `Shadows.shadowOf(ctx.contentResolver)
  .registerInputStream(uri, stream)` (verified against the real 4.14.1
  `shadows-framework` classfile with javap).
- **Round 4** — pending (this spec's push).
