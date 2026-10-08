# Android Cloud Provider Injection — Architecture v1

Status: ARCHITECTURE (no code change yet — this spec is the build contract for the P19A–P19D slices).
Source: studied thread 6ac64b88 (msgs [1868] root-cause map, [1872] 24-section deep-dive, [2121] pending table "Android Secure cloud credentials + actual provider injection/runtime controller — 🔴") + current main `8b9820e` code audit.
Evidence: exact code states quoted in §1.

## 0. What this is / is not

Cloud injection = **the governed path by which a configured, authenticated cloud provider
enters the runtime without a secret ever touching source, build config, logs, or the UI
layer** — and with *state* that the router can reason about.

It is NOT: the API key. It is the composition of `SecretStore → ProviderConfigRepository →
ProviderFactory → LolaRuntimeController → IntelligenceRouter`, replacing the fail-closed
empty-list default with a real, observable, cancelable cloud path.

Stdlib + androidx only (DataStore 1.x; Keystore via `javax.crypto`). No new heavyweight
dependency. Kotlin.

## 1. Current state (audited, main 8b9820e)

| Piece | State | Evidence |
|---|---|---|
| `AIProvider` interface (id/isLocal/health/generate) | 🟢 exists | `engine/AIProvider.kt` |
| `ProviderHealth(ready, detail)` — 2 states | 🟡 too coarse | `health() = ProviderHealth(true, "External provider configured")` — config existence reported as ready |
| `OpenAiCompatibleProvider` (HTTPS required, transport seam) | 🟢 exists | `engine/OpenAiCompatibleProvider.kt`; transport = `UrlConnectionTransport` fixed 15s/60s, `check()`/`error()` = untyped failures |
| `IntelligenceRouter(local, external = emptyList())` | 🟢 exists, cloud **never injected** | `MainActivity.kt:24` → `LolaChatBridge(IntelligenceRouter(localEngine))` — `external` stays `[]` |
| `BrainOrchestrator(external = UnavailableExternalProvider)` | 🟢 fail-closed placeholder | `brain/BrainOrchestrator.kt:16` |
| `AdaptiveExecutionController` (P37: AUTO/OFFLINE/DEEP → plan) | 🟢 exists | 54l, policy-driven route plans |
| `ResourceGovernor` (P8: thermal/RAM/battery → decision) | 🟢 exists | `resource/ResourceGovernor.kt` |
| `RuntimeReadiness(RuntimeProof)` (externalProviderPassed/failoverPassed booleans) | 🟢 exists, booleans never set true | `validation/RuntimeReadiness.kt` |
| Secret store / credential envelope | 🔴 missing | no `security/` package; `ExternalProviderConfig.apiKey: String` is a plain field |
| Provider config persistence | 🔴 missing | no DataStore dep; nothing survives relaunch |
| Provider state machine | 🔴 missing | only `ready: Boolean` |
| Typed provider failures | 🔴 missing | `check(response.code in 200..299)` throws one generic `IllegalStateException` for 401/429/500 |
| Cancellation / request lifecycle | 🔴 missing | synchronous `HttpURLConnection`, no request id |
| LOCAL_ONLY = network-deny proof (instrumentation) | 🔴 missing | unit test only, no zero-outbound spy |
| `android:allowBackup="false"` + `INTERNET` | 🟢 foundations right | `AndroidManifest.xml:2-3` |
| DataStore dependency | 🔴 missing | `android/app/build.gradle.kts` — compose/activity/material3/lifecycle only |

Root cause (thread [1868], confirmed): the router knows how to use cloud providers, but
`MainActivity` never supplies one. The fix must NOT be "add a key to source"; it is the
composition layer.

## 2. Target architecture

```
                     ┌────────────────────┐
                     │     Compose UI     │  (chat / settings / model screens)
                     └─────────┬──────────┘
                               │ intent only — no provider objects, no keys
                               ▼
                     ┌────────────────────┐
                     │    LolaViewModel   │
                     └─────────┬──────────┘
                               ▼
              ┌────────────────────────────────┐
              │     LolaRuntimeController      │  GOVERNING LAYER (new: runtime/)
              │  request id, mode, lifecycle,  │
              │  cancellation, one heavy gen   │
              └──────┬─────────────────────────┘
      ┌──────────────┼───────────────────┐
      ▼              ▼                   ▼
┌────────────┐ ┌──────────────────┐ ┌─────────────────────────┐
│ Local      │ │ Cloud Runtime    │ │ CEE / LCF Runtime       │
│ GgufLocal  │ │ ProviderFactory  │ │ deterministic (P17)     │
│ Engine     │ │  + state machine │ │                         │
└─────┬──────┘ └────────┬─────────┘ └────────────┬────────────┘
      │                 │                        │
      ▼                 ▼                        │
  ResourceGovernor ◄── AdaptiveExecutionController (P37)
      │                 │
      └────────┬────────┘
               ▼
        IntelligenceRouter (existing — now with real `external` list)
               │
               ▼
        Claim-level evidence (P10 hybrid → claim comparator, later slice)
               │
               ▼
        Response envelope (provider, local/cloud, confidence, evidence, needsRecheck)

   Injection spine (build-time + settings-time):
   SecretStore (Keystore AES-GCM) ─► ProviderConfigRepository (DataStore)
        ─► ProviderFactory ─► RuntimeController ─► Router.external
```

Package reorganization (target; existing files move, not rewritten):
```
com.msa.lola
├── app/        LolaApplication (composition root — ONLY place that wires factories)
├── ui/         chat/ settings/ model/  (today: chat/ + MainActivity)
├── runtime/    LolaRuntimeController, RuntimeState, InferenceSession, SessionCoordinator
├── routing/    IntelligenceRouter, RoutingPolicy (=AdaptiveExecutionController), RouteDecision
├── local/      GgufLocalEngine, GgufModelStore, AndroidModelLoader, CeeEngine, LcfRuntime
├── cloud/      OpenAiCompatibleProvider, ProviderFactory, ProviderTransport, ProviderState
├── security/   SecretStore, KeystoreCipher
├── data/       ProviderConfigRepository, ModelRepository
├── resource/   ResourceGovernor, AndroidResourceProbe (existing)
└── evidence/   Claim, ClaimComparator, EvidenceSynthesizer (P10 upgrade, later)
```
`MainActivity` becomes a dumb host: creates nothing but the ViewModel + Application
composition root. Today it hand-builds `GgufLocalEngine + AndroidModelLoader +
IntelligenceRouter` — that moves into `LolaApplication`/controller.

## 3. Security model (the non-negotiables)

1. **Two-store split.** Non-secret provider config (id, baseUrl, model, enabled) →
   `ProviderConfigRepository` in DataStore. The API token → `SecretStore` envelope only.
   Never both in one blob, never token in DataStore.
2. **SecretStore envelope.** One non-exportable Keystore master key (AES/GCM,
   `KeyGenParameterSpec` 256-bit) encrypts each credential; stored ciphertext + IV in
   app-private storage. Decrypt only when a provider is about to be used; the plaintext
   lives in a local `val` for the request, is placed in the `Authorization` header, and
   is never cached in a singleton, never logged, never in exception messages, never in
   `BuildConfig`, never in `strings.xml`, never in crash reports.
3. **LOCAL_ONLY is a network-DENY policy, not a preference.** When the active mode is
   LOCAL_ONLY, the cloud runtime is not merely deprioritized — its transport is
   unregistered for the request. Even if GGUF crashes, the model is missing, a provider
   is configured AND authenticated, and Wi-Fi is on, **zero** outbound cloud requests may
   occur. Proven by an instrumentation-level network spy (request counter must stay 0),
   not by unit-test assertion alone.
4. **AUTO has a privacy policy.** Deterministic sensitivity classifier (no AI magic in v1):
   local file contents, device paths, credential-shaped strings, private documents, local
   DB contents → local-preferred (CEE → GGUF → cloud only if all local unavailable).
   Everything else → normal AUTO. The classifier categories are data-driven (a list of
   rules), reviewable in source.
5. **HYBRID is visible.** Dual-source inference is deliberate; the response envelope says
   which sources answered (`provenance`, `evidenceState`) and the UI surfaces it.
6. **No silent prompt queuing.** WorkManager may sync *data*; an *AI prompt* is sent only
   on explicit user action (Retry), never auto-flushed hours later when Wi-Fi returns.
   Offline UI = `[Use local] [Retry]`, not a silent queue.

## 4. Provider state machine (replaces `ProviderHealth.ready: Boolean`)

```
UNCONFIGURED ──config saved──► CONFIGURED ──connect ok──► REACHABLE
                                                        │
              DISABLED ◄──user off──────────────────────┤  auth ok
              MISCONFIGURED ◄──scheme/format invalid────┤────────► AUTHENTICATED
              NETWORK_UNAVAILABLE ◄──no link────────────┤            │
              AUTH_FAILED ◄──401────────────────────────┤            ▼
              RATE_LIMITED ◄──429───────────────────────┘           READY
              TIMEOUT / SERVER_ERROR ◄──transient── (any state)
```
Invariants:
- `CONFIGURED ≠ REACHABLE ≠ AUTHENTICATED ≠ READY`. "Configured" is never reported as
  ready (fixes the current `health()` lie).
- Health is **probed**, not assumed: `health()` performs at most a cheap reachability
  check (GET or a bounded request) and returns the state + detail; the router reads
  state, the UI displays it.
- Transient failures (TIMEOUT, SERVER_ERROR, RATE_LIMITED) downgrade from READY but keep
  CONFIGURED; AUTH_FAILED and MISCONFIGURED clear reachability.
- Typed results replace `check()`/`error()`:
  `ProviderResult = Success | AuthenticationFailure | RateLimited | Timeout |
  NetworkUnavailable | ServerFailure | InvalidResponse | Cancelled`.
  Router policy per type: 401 → no retry, state AUTH_FAILED; 429 → backoff, RATE_LIMITED;
  timeout → fall back local if AUTO; offline → local; 500 → limited retry; cancel → stop.

## 5. ProviderFactory + injection (the "cloud injection" proper)

```
ProviderConfigRepository (DataStore: id/baseUrl/model/enabled)
        +
SecretStore (Keystore AES-GCM: token ciphertext per provider id)
        │
        ▼
ProviderFactory.create(config, secret) : AIProvider     // today: only OpenAiCompatible
        │                                  // tomorrow: Groq-compatible, LOLA server —
        ▼                                  // new backends satisfy AIProvider, no router rewrite
LolaRuntimeController.registerProviders(factory, store, repo)
        │
        ▼
IntelligenceRouter(local, external = <real providers>)   // the empty list becomes real
```
- `ProviderFactory` is the single place that constructs providers; the UI never does
  (removes `OpenAiCompatibleProvider(...)` from screens).
- Factory output is state-tracked from birth: a freshly created provider starts
  UNCONFIGURED → CONFIGURED, and only an explicit probe may advance it.
- Settings screen writes config (DataStore) and secret (SecretStore) separately, with
  token input masked and never echoed back; "test connection" triggers a REACHABLE +
  AUTHENTICATED probe and shows the resulting state.
- Removal/deactivation flips DISABLED without deleting the secret (re-enable is
  instant); an explicit "remove provider" deletes config AND secret.

## 6. Runtime controller + request lifecycle

- `InferenceSession(requestId, mode, route, provider, startedAt, cancellation, result,
  evidence)` — every request has an id and an owner.
- `SessionCoordinator` decides queue / cancel-previous / reject: **one heavyweight GGUF
  generation at a time** (RAM + thermals); cloud requests may run but are bound to the
  session for cancellation.
- Cancellation: "Stop" propagates to the transport (connection abort) and to the session
  state; a response arriving after cancellation/screen-close updates nothing (no stale
  state). This is the fix for the current synchronous `HttpURLConnection` with no
  lifecycle ownership.
- The controller is the only component that sees mode + resources + network + provider
  state together; it produces the `ExecutionPlan` (via the existing
  `AdaptiveExecutionController`) and enforces the privacy classifier before any cloud
  call. `ResourceGovernor` sits above GGUF as in P8: software does not cool hardware —
  it reduces workload (threads/context/tokens) and lets Android's thermal system recover.

## 7. Model lifecycle (adjacent, specified here because injection depends on it)

Explicit model states: `NONE → DISCOVERED → VALIDATING → READY_TO_LOAD → LOADING →
LOADED → BUSY → UNLOADING → ERROR` (replaces `ready=true/false`). App startup only
*discovers* metadata; a GGUF load is lazy (first request that actually needs it).
"SmolLM2 135M — Ready, not loaded" vs "Loaded — 220 MB RAM" must be distinguishable in
the UI; they are operationally different states.

## 8. Brain/engine convergence (note for the build slices)

Two parallel provider abstractions exist today: `engine.AIProvider` (suspend,
GenerateResult) and `brain.ExternalProvider` (sync, ExternalBrainResponse). v1 keeps
both working; the RuntimeController is the convergence point — `brain.ExternalProvider`
gets an adapter over the injected `engine.AIProvider` so the brain layer stops defaulting
to `UnavailableExternalProvider` once real cloud injection exists. No behavior change
while no provider is configured (placeholder stays fail-closed).

## 9. Falsification tests required before "production GREEN" (thread [1872] §23, kept)

- **Privacy**: LOCAL_ONLY + configured+authenticated cloud → outbound request counter = 0
  (instrumentation network spy). Offline local document → never silently uploaded.
  `strings`/logcat scan → no API key anywhere in the APK or logs.
- **Routing**: local unavailable → AUTO cloud; cloud unavailable → AUTO local; both
  unavailable → controlled error (not a crash); thermal SEVERE → GGUF denied; low RAM →
  model unload/degrade.
- **Hybrid**: identical answers → agreement; paraphrase of the same claim → agreement
  (this is what P10's string-normalize currently gets WRONG — tracked as the claim-level
  upgrade, not a v1-injection blocker); numerical disagreement → conflict; negation →
  conflict; cloud timeout → single-source local with `needsRecheck`.
- **Lifecycle**: rotation mid-inference; background/foreground; kill/relaunch (config and
  secret survive, provider starts CONFIGURED not READY); network drops mid-request →
  Timeout state, no stale state update.
- **Concurrency**: double-send → coordinator serializes heavy work; Stop mid-generation →
  transport aborted, session CANCELLED; model switch mid-generation → old session
  cancelled cleanly.

## 10. v1 vertical slice (build order; each slice = RED probe → GREEN → tests → triple-registration → PR)

| Slice | Scope | Exit proof |
|---|---|---|
| **P19A** Runtime controller + composition root | `runtime/` package; `LolaApplication` wires it; `MainActivity` shrinks to dumb host; nothing cloud yet | app boots, chat works local-only, controller owns the router |
| **P19B** Secret store + provider config repository | `security/` (Keystore AES-GCM) + `data/` (DataStore; add `androidx.datastore:datastore-preferences` 1.x); settings screen writes/reads | token round-trip encrypted at rest; config survives relaunch; token absent from DataStore file |
| **P19C** Provider factory + real injection | `cloud/ProviderFactory`; controller injects into `IntelligenceRouter.external`; brain adapter (§8) | configured provider actually answers a chat (real HTTPS probe in unit test via `ProviderTransport` seam; real endpoint in instrumentation) |
| **P19D** State machine + governed AUTO/LOCAL/HYBRID | `ProviderState` (§4) + typed `ProviderResult` (§4) + privacy classifier (§3.4) + LOCAL_ONLY network spy | the 9 falsification test groups (§9) all pass; `RuntimeProof.externalProviderPassed/failoverPassed` flip true |

Deferred (recorded, not built in v1): P19E lifecycle+cancellation hardening (skeleton in
A/C), P19F CEE Android integration, P19G claim-level hybrid validation (P10 upgrade),
P19H instrumentation adversarial suite (starts in D), P19I physical-device thermal/RAM,
P19J production-readiness gate.

## 11. Open decisions (Fatah's call)

1. v1 provider scope: OpenAI-compatible only (recommended — factory already supports
   more), or also Groq-compatible endpoint from the start.
2. Token entry UX: manual paste (v1) vs OAuth-style flow (needs a server; later).
3. Whether the privacy classifier's default-sensitive categories ship enabled-by-default
   (recommended) or opt-in.
