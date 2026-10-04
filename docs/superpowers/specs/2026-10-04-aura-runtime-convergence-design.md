# AURA Runtime Convergence Design

Date: 2026-10-04
Status: Proposed for implementation after user review
Repository: mohd012z/lola
Base: main@3b25683118c54f80bdb9a62fa73ff39492e9efe1

## Intent

Converge LOLA AURA from a collection of individually tested runtime pieces into one auditable execution path that is cancellable, fail-closed for unknown resource requirements, qualification-aware, and backed by one canonical Android MNN native boundary.

The first implementation slice focuses on four critical weaknesses already evidenced in main:

1. Native cancellation can be blocked by host locking and has additional lifecycle races.
2. Unknown RAM/storage/startup requirements are encoded as zero and can pass resource gates.
3. Adaptive engine selection exists but is not the authoritative execution-time provider-binding path.
4. Two Android native MNN trees expose overlapping, ABI-incompatible responsibilities.

The deep-dive also found two constraints that must shape the implementation:

- generic telemetry qualification is not equivalent to physical-device attested qualification;
- the current `MNNImageProvider` is explicitly benchmark-only and must remain fail-closed for production until production admission evidence is available.

## Approaches considered

### A. Minimal patch-in-place

Patch the lock, replace zero with `None`, and call `select_adaptive_engine()` from `AuraSeed.select_provider()`.

Advantages: smallest diff.

Rejected because it leaves stale provider binding, mixes semantic job creation with device-dependent execution routing, does not distinguish generic qualification from attested production admission, and preserves native ABI ambiguity.

### B. Flag-day AURA rewrite

Replace `AuraSeed`, provider runtime, qualification, and native boundaries in one redesign.

Advantages: clean theoretical architecture.

Rejected because it creates unnecessary regression risk across an already well-tested subsystem and would make rollback and evidence attribution difficult.

### C. Convergence bridge (recommended)

Preserve existing deterministic behavior by default, add explicit execution-time adaptive binding for engine-backed production paths, strengthen evidence semantics, and migrate native ownership incrementally.

Advantages: fail-closed, testable in slices, backwards compatible, and reversible.

## Success criteria

The convergence slice is successful only when all of the following are true:

- Cancellation can reach an active native generation without waiting for the generation critical section.
- Idle/late cancellation cannot poison the next generation.
- `close()` requests cancellation before waiting for an active generation and cannot destroy a context while it is still in use.
- Lock ordering is explicit and regression-tested so cancellation/close/generation cannot deadlock each other.
- Unknown resource requirements cannot qualify for production merely because they were represented as numeric zero.
- Benchmark mode may explicitly tolerate unknown resource dimensions, but ranking/hysteresis remain deterministic and never compare `None` directly with integers.
- Profiles created from incomplete generic telemetry are not silently treated as production-grade resource evidence.
- Execution-time adaptive routing consumes capsule gates, qualification/admission evidence, engine profile, and device budget before binding an engine-backed provider.
- Production admission is distinguishable from generic benchmark qualification.
- Existing deterministic provider selection remains available for non-engine providers and backwards-compatible tests.
- MNN remains benchmark-only until an accepted production-admission proof is explicitly supplied; this slice must not turn benchmark evidence into production authority.
- `android/aura_mnn_native` is designated the canonical generation ABI.
- The secondary native tree cannot be mistaken for the production generator and its incompatible ABI is documented.
- Useful introspection concepts are inventoried but unsafe pointer-lifetime behavior is not copied into the canonical runtime.
- Existing AURA tests remain green and new regression tests cover every changed invariant.
- No physical-device success is claimed unless separately proven on a real Android device.

## Non-goals for this slice

- Thermal governor implementation.
- OpenCL production enablement.
- Crash-resume persistence.
- Hardware-backed device attestation implementation.
- File-backed artifact transport redesign.
- Full removal of the secondary native tree.
- Claiming production-ready MNN inference without physical-device proof.

These remain follow-on work after the convergence boundary is stable.

## Current-state deep-dive findings

### 1. Cancellation and lifecycle

`AndroidMNNNativeHost.generate_image()` currently holds the same host lock around the long native `generate` call that `cancel()` must acquire. This can delay cancellation until inference has already returned.

The canonical C++ adapter itself uses an atomic `cancel_requested` flag and a per-context `run_mutex`, so the native layer is capable of cooperative cancellation while inference is active.

Additional races discovered during design review:

- an idle `aura_mnn_cancel()` sets the native cancel flag, and the next generation currently consumes that flag as `AURA_MNN_ERR_CANCEL_REQUESTED`;
- a host implementation that snapshots a handle, releases its lifecycle lock, then calls `cancel(handle)` can race with `close()` destroying that handle;
- `close()` that merely waits for the generation lock can block for the full inference duration unless it requests cancellation first;
- inconsistent lock order between generation and close could introduce a new deadlock while fixing the original one.

### 2. Unknown resource semantics

`estimate_engine_profile()` currently records unevidenced RAM/storage/startup requirements as `0`. `profile_fits()` interprets those values literally, so unknown can look cheaper and safer than measured values.

Changing fields to `None` creates two secondary requirements:

- `_rank()` must normalize unknown benchmark fields to explicit worst-case ranking keys rather than compare `None` and `int`;
- hysteresis must define behavior when current or challenger latency is unknown.

A further consequence is intentional: a telemetry-estimated profile with unknown RAM/storage cannot automatically become production-eligible. Production requires a profile whose required resource dimensions are explicitly configured or evidenced.

### 3. Qualification provenance gap

`QualificationResult` from the generic telemetry path can become `QUALIFIED` after a small number of successful samples. Separately, AURA contains a physical-device qualification and challenge/attestation chain.

Those two forms of evidence are not equivalent. A production router must not interpret generic `QUALIFIED` as proof of physical-device qualification.

The routing design therefore needs an explicit admission/provenance boundary. Benchmark selection may use generic qualification; production selection of a native MNN engine must require production-admission evidence appropriate to the deployment policy.

### 4. MNN is currently benchmark-only

`MNNImageProvider.execute()` rejects execution unless `benchmark_mode=True` and the structural probe is benchmark-admitted.

This is a useful safety property and must not be bypassed merely to make adaptive production routing appear complete. The convergence slice may wire and test a production routing seam, but MNN production execution remains fail-closed until an accepted production admission object is provided.

### 5. Provider binding has a time-of-check/time-of-use gap

`AuraSeed.create_job()` currently selects a provider and stores its id in the queued ticket. `ProviderRuntime.execute()` later trusts that stored provider id if an adapter exists.

For adaptive engines, device conditions, qualification, or availability can change between queueing and execution. A provider chosen at semantic job-creation time can therefore be stale by execution time.

The convergence design moves adaptive engine binding to the execution boundary rather than making `AuraSeed` itself the device policy engine.

### 6. Native ABI duplication is more severe than directory duplication

The two native trees export overlapping symbol names but use incompatible context representations:

- canonical `android/aura_mnn_native`: integer handles (`int64_t`);
- compatibility `android/aura_native`: raw `AuraMnnContext*` pointers.

They also use different error-code families and expose different metadata functions. Accidentally binding the wrong library is therefore an ABI hazard, not merely a documentation problem.

The compatibility tree contains useful ideas (`aura_mnn_abi_version`, backend identity, tensor introspection), but its current tensor-name export stores pointers derived from temporary map keys while its header promises names remain owned by the context. That ownership promise is not satisfied by the implementation and must not be copied as-is.

### 7. Native build proof is narrower than runtime convergence

The current native workflow proves the pinned MNN revision, arm64 Android build, and presence of five canonical symbols. It does not yet prove ABI version, actual backend identity, Python/native contract compatibility, or post-merge execution behavior.

These are follow-on CI improvements, but the canonical source-of-truth change should make the intended ABI explicit now.

## Design

### 1. Cancellation-safe lifecycle state machine

Use two host locks with one explicit ordering rule:

- `_generation_lock`: owns the single-generation critical section;
- `_state_lock`: protects `_handle`, `_backend`, `_closed`, and active-generation state.

No code may wait for `_generation_lock` while holding `_state_lock`.

#### Generation

1. Validate the configured model path.
2. Acquire `_generation_lock`.
3. Under `_state_lock`, reject closed state, ensure/create the context, snapshot the handle, and mark generation active.
4. Release `_state_lock`.
5. Invoke native `generate(handle, ...)` while still owning `_generation_lock`.
6. In `finally`, clear active-generation state under `_state_lock`.
7. Release `_generation_lock`.

#### Cancellation

Cancellation must never wait for `_generation_lock`.

- Under `_state_lock`, determine whether a generation is actually active.
- If no generation is active, cancellation is a no-op and must not poison the next run.
- If active, invoke the canonical native cancellation operation through a lifetime-safe path.

The canonical native adapter must also prevent a stale late cancellation from being interpreted as cancellation of a future run. The implementation and tests must cover this explicitly rather than relying on timing.

#### Close

1. Under `_state_lock`, atomically mark the host closed so no new generation can start.
2. If a generation is active, request native cancellation before waiting.
3. Release `_state_lock`.
4. Acquire `_generation_lock` to wait for any active generation to leave the native call.
5. Detach/destroy the handle exactly once.

Tests must prove close/cancel/generate interleavings, not only sequential idempotence.

### 2. Explicit unknown resource semantics

Change resource/latency evidence fields in `EngineProfile` to optional values where `None` means genuinely unknown:

- `min_ram_mb: int | None`
- `min_storage_mb: int | None`
- `expected_startup_ms: int | None`
- `expected_generation_ms: int | None`

Production profile fitting is fail-closed for unknown values relevant to active device budgets.

Benchmark fitting may use `allow_unknown=True` explicitly.

Unknown ranking rule in benchmark mode:

- known values rank ahead of unknown values after hard preference dimensions;
- unknown latency cannot win merely because it lacks a number;
- hysteresis applies only when both current and challenger latency are known and positive; otherwise keep the current eligible engine unless a higher-priority/reliability/quality dimension already selected the challenger.

`estimate_engine_profile()` must emit `None` for unevidenced dimensions. Such profiles are benchmark/learning evidence by default, not automatic production resource proof.

### 3. Separate semantic job creation from adaptive execution-time binding

`AuraSeed` remains the authority for:

- immutable execution capsule;
- idempotent logical job creation;
- legal job state transitions;
- deterministic legacy/non-engine selection when explicitly used.

A new execution-time routing seam handles engine-backed adaptive binding.

Recommended interface shape:

`ProviderRoutingStrategy.select(job, providers, routing_context) -> RoutingDecision`

`RoutingContext` contains only operational evidence needed for routing, such as:

- device budget;
- engine candidates/profiles;
- selection mode;
- current engine id;
- production admission evidence when required.

`RoutingDecision` should be immutable and auditable, carrying at minimum:

- provider id / engine id;
- mode;
- capsule fingerprint;
- qualification/admission identity;
- profile identity or fingerprint;
- device-budget identity/fingerprint;
- deterministic decision id/hash.

For backwards compatibility, jobs may still be created with a deterministic pre-bound provider when no adaptive routing strategy is used.

For adaptive engine-backed execution, binding occurs immediately before transition to `RUNNING`. This closes the queue-time stale-selection gap.

Avoid an import cycle: `AuraSeed` must not import the concrete adaptive router. Define a small routing protocol in a neutral boundary and inject the implementation.

### 4. Distinguish benchmark qualification from production admission

Do not overload one `status == "QUALIFIED"` string with multiple trust levels.

The convergence layer should model at least:

- benchmark qualification: generic measured execution evidence;
- production admission: explicit evidence that satisfies deployment policy.

For native MNN on Android, production admission should ultimately be derived from the physical-device qualification/attestation path and bound to the relevant build/runtime/resource identity.

This slice does not fabricate that proof. If no acceptable production admission exists, production MNN routing must fail closed.

### 5. MNN provider execution mode

Replace the ambiguous boolean concept over time with an explicit execution mode, while preserving compatibility during migration:

- `BENCHMARK`: structural probe + benchmark admission;
- `PRODUCTION`: requires a valid production admission object bound to the provider/runtime identity.

The first convergence implementation may leave production MNN disabled while establishing and testing the contract. That is preferable to turning a benchmark provider into an unproven production provider.

### 6. Canonical Android native boundary

Canonical production generation implementation: `android/aura_mnn_native`.

Reasons:

- it owns the real Diffusion API execution path;
- it is already covered by the native build-proof workflow;
- the Python host contract already models integer native handles, matching this tree.

Migration rules for this slice:

- mark `android/aura_native` compatibility/introspection-only;
- document that its pointer ABI is incompatible with the canonical integer-handle ABI;
- do not delete it yet;
- do not port its tensor-name pointer implementation as-is;
- inventory `abi_version`, backend identity, and tensor-contract introspection as features to reimplement safely in the canonical tree;
- update stale canonical README language so the real adapter is accurately described;
- ensure workflow/docs name `android/aura_mnn_native` as the only production generation boundary.

A follow-on native migration can add explicit ABI-version/backend-introspection symbols to the canonical library, then move safe tensor introspection and delete the compatibility tree after call-site and CI proof.

## Compatibility

- Existing callers of `AuraSeed()` without adaptive execution routing retain deterministic behavior.
- Existing `EngineProfile` integer construction remains valid.
- Benchmark mode explicitly opts into unknown resource acceptance.
- Existing native create/generate/cancel/destroy/runtime-version symbols are not renamed in this slice.
- MNN benchmark tests remain valid; production MNN remains fail-closed without admission proof.

## Testing strategy

### Cancellation/lifecycle regression

Add a blocking fake native API and deterministic threading events.

Prove:

- `cancel()` is observed before blocked generation is released;
- idle cancellation does not cancel the next generation;
- a late cancellation cannot poison the next generation;
- `close()` requests cancellation before waiting;
- destruction occurs exactly once and only after generation exits;
- new generation after close fails;
- repeated cancel/close are safe;
- no tested lock interleaving deadlocks.

### Unknown-resource regression

Prove:

- production profile fitting rejects relevant unknown RAM/storage/latency evidence;
- benchmark mode may explicitly allow unknowns;
- estimator returns `None` rather than zero for unevidenced dimensions;
- ranking with mixed known/unknown values is deterministic and does not raise `TypeError`;
- hysteresis with unknown latency is explicitly defined.

### Routing regression

Prove:

- capsule location/network/quality gates apply before adaptive engine preference;
- generic unqualified candidates are rejected;
- production-native candidates without production admission are rejected;
- benchmark candidates can be selected under benchmark policy;
- stale queue-time provider metadata cannot bypass execution-time routing;
- routing decision identity changes when relevant qualification/profile/budget evidence changes;
- existing deterministic `AuraSeed` behavior remains unchanged when no adaptive router is injected.

### Native-source-of-truth regression

Prove/document:

- only `android/aura_mnn_native` is described as the canonical generator;
- canonical and compatibility ABIs are explicitly distinguished;
- stale README claims are removed;
- unsafe compatibility tensor-name ownership is not promoted into the canonical API.

### Repository verification

Run targeted AURA tests, then the full pytest suite. Treat unrelated repository failures as failures to report, not as reasons to claim the branch is green. Run the relevant native GitHub Actions build proof for native changes.

## Rollout

1. Add failing lifecycle/cancellation regression tests.
2. Implement host lifecycle fix and any minimal canonical-native cancellation semantic fix required by the tests.
3. Add failing unknown-resource/ranking/hysteresis tests.
4. Implement explicit unknown semantics.
5. Add routing/admission regression tests.
6. Implement the execution-time routing strategy and immutable routing decision.
7. Preserve MNN benchmark-only behavior unless production-admission evidence is explicitly provided.
8. Update native source-of-truth/stale documentation.
9. Run targeted AURA tests.
10. Run full repository pytest.
11. Run relevant GitHub Actions checks.
12. Do not mark physical-device generation green without real-device evidence.

## Rollback

All implementation work occurs on a dedicated branch. The convergence bridge preserves legacy deterministic routing for callers that do not opt into adaptive execution-time binding. No persistent schema is changed in this slice, so rollback is a branch/commit revert rather than a data migration.

## Follow-on sequence

After this convergence slice is verified:

1. safe canonical ABI version/backend/tensor introspection;
2. artifact cleanup and file-backed artifact handles;
3. crash/retry persistence and retry-attempt identity;
4. Android thermal/power governor;
5. runtime/model/device-partitioned telemetry;
6. stronger model fingerprint/probe ladder;
7. complete-decode validation;
8. hardware-backed device evidence;
9. device-qualified OpenCL;
10. protected main with mandatory AURA CI.
