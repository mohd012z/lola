# AURA Runtime Convergence Design

Date: 2026-10-04
Status: Proposed for implementation
Repository: mohd012z/lola
Base: main@3b25683118c54f80bdb9a62fa73ff39492e9efe1

## Intent

Converge LOLA AURA from a collection of individually tested runtime pieces into one production execution path that is cancellable, fail-closed for unknown resource requirements, qualification-aware, and backed by one canonical Android MNN native boundary.

The first implementation slice intentionally focuses on four critical weaknesses already evidenced in main:

1. Native cancellation can be blocked by the host lock during generation.
2. Unknown RAM/storage/startup requirements are encoded as zero and can pass resource gates.
3. Adaptive engine selection exists but is not the production provider-routing authority.
4. Two Android native MNN trees expose overlapping but inconsistent runtime responsibilities.

## Success criteria

The convergence slice is successful only when all of the following are true:

- Cancellation can reach the native runtime while generation is in progress without waiting for the generation critical section.
- Unknown resource requirements cannot qualify for production merely because they were represented as numeric zero.
- Production routing can consume qualified EngineCandidate evidence and DeviceBudget through the adaptive selector before binding a provider.
- Benchmark mode may still admit explicitly unknown evidence when policy allows it.
- Existing deterministic provider selection remains available for non-engine providers and backwards-compatible tests.
- One Android MNN native path is designated canonical; the secondary path is treated as compatibility/introspection-only during migration and cannot silently claim generation capability.
- Existing AURA tests remain green and new regression tests cover every changed invariant.
- No physical-device success is claimed unless separately proven on a real Android device.

## Non-goals for this slice

- Thermal governor implementation.
- OpenCL production enablement.
- Crash-resume persistence.
- Hardware-backed device attestation.
- File-backed artifact transport redesign.
- Full removal of the secondary native tree in the same change.

These remain follow-on work after the convergence boundary is stable.

## Current-state findings

### Cancellation

`AndroidMNNNativeHost.generate_image()` currently keeps the same re-entrant lock around the native `generate` call that `cancel()` must acquire. A long-running native call can therefore prevent the cancellation request from reaching the native API until generation returns.

### Unknown resource semantics

`estimate_engine_profile()` records unknown RAM/storage/startup requirements as `0`, while `profile_fits()` interprets zero literally. In production this makes unknown requirements appear maximally cheap and safe.

### Routing split

`AuraSeed.select_provider()` independently selects by availability, capability, location, quality and cost. `select_adaptive_engine()` separately gates on qualification, profile fit, quality and hysteresis. Production orchestration does not currently have one authoritative route joining these decisions.

### Native duplication

`android/aura_mnn_native` contains the real diffusion generation adapter and is the target of the native build-proof workflow. `android/aura_native` contains overlapping MNN session/introspection code but its generation entry does not perform real generation. Two implementation centers create ABI, build and documentation drift risk.

## Design

### 1. Cancellation-safe host locking

Split host synchronization into two concepts:

- `_state_lock`: protects lifecycle state (`_handle`, `_backend`, `_closed`).
- `_generation_lock`: prevents simultaneous generation calls on one native context.

Generation flow:

1. Validate model path.
2. Ensure context under `_state_lock`.
3. Snapshot the live handle under `_state_lock`.
4. Release `_state_lock`.
5. Hold `_generation_lock` while invoking native `generate(handle, ...)`.

Cancellation flow:

1. Snapshot the live handle under `_state_lock`.
2. Release `_state_lock`.
3. Call native `cancel(handle)` without waiting for `_generation_lock`.

Close flow:

- Mark closed and detach the handle under `_state_lock`.
- Serialize destruction against generation using `_generation_lock` so the native context is not destroyed while a generation call is still using it.

This preserves single-generation ownership while allowing asynchronous cancellation to reach native code.

### 2. Explicit unknown resource semantics

Change `EngineProfile` resource requirements to permit `None` for unknown measured values:

- `min_ram_mb: int | None`
- `min_storage_mb: int | None`
- `expected_startup_ms: int | None`
- `expected_generation_ms: int | None`

Introduce profile-fit policy through an `allow_unknown` flag:

- production selection: `allow_unknown=False`
- benchmark discovery: `allow_unknown=True`

When a device budget sets a hard limit and the matching profile requirement is unknown, production rejects the candidate. Unknown is never treated as zero.

`estimate_engine_profile()` will return `None` for fields it cannot evidence rather than fabricating zero.

### 3. One qualification-aware routing seam

Do not replace `AuraSeed` with adaptive engine selection globally because AURA may route providers that are not image engines.

Instead add a narrow provider-binding seam:

`AdaptiveProviderRouter`

Inputs:

- registered `CapabilityProvider` metadata
- `EngineCandidate` set keyed by provider/engine id
- `DeviceBudget`
- capability
- `ExecutionCapsule`
- selection mode
- optional current engine id

Order of authority:

1. ExecutionCapsule hard gates remain authoritative for allowed location, network permission and quality floor.
2. Candidate must correspond to an already eligible registered provider.
3. Adaptive selector applies qualification, profile fit, quality, ranking and hysteresis.
4. Selected engine id binds back to the provider id.

`AuraSeed.create_job()` remains backwards compatible by default. It gains an optional routing strategy dependency; without one it preserves existing deterministic selection. Production image/MNN wiring can inject `AdaptiveProviderRouter`.

This avoids a flag day and lets tests migrate incrementally.

### 4. Canonical Android native boundary

Canonical generation implementation: `android/aura_mnn_native`.

Reasons:

- It owns the real Diffusion API execution path.
- It is already covered by the AURA native build-proof workflow.
- Its ABI already includes create/generate/cancel/destroy/runtime-version.

Migration policy for this slice:

- Mark `android/aura_native` as compatibility/introspection-only.
- Add a deprecation/readme note preventing it from being treated as the production generation implementation.
- Do not delete it yet.
- Inventory any useful model/tensor introspection contract there for a later move into the canonical tree.
- Ensure docs and workflow language identify `android/aura_mnn_native` as the canonical generation boundary.

A later dedicated migration can move introspection APIs and delete the compatibility tree after call-site and CI proof.

## Compatibility

- Existing callers of `AuraSeed()` without a routing strategy keep current deterministic behavior.
- Existing tests that construct `EngineProfile` with integer values remain valid.
- Benchmark selection explicitly opts into unknown resource acceptance.
- Native C ABI symbols are not renamed in this slice.

## Testing strategy

### Cancellation regression

Add a blocking fake native API that enters generation and waits. Start `generate_image()` in one thread, invoke `cancel()` from another, and assert cancel is observed before generation is released.

Also verify `close()` does not destroy the handle until an active generation finishes.

### Unknown-resource regression

Add tests proving:

- production `profile_fits` rejects unknown RAM/storage when those budgets are authoritative;
- benchmark mode may allow unknown requirements;
- `estimate_engine_profile` emits `None` rather than zero for unevidenced resource dimensions.

### Router regression

Add tests proving:

- unqualified candidates are rejected in production;
- capsule location/network gates apply before adaptive selection;
- the selected adaptive engine maps to the matching provider;
- existing `AuraSeed` default routing behavior remains unchanged.

### Native-source-of-truth regression

Update native documentation/workflow checks so only the canonical tree is described as production generation. No deletion in this slice.

## Rollout

1. Add failing tests for cancellation and unknown-resource behavior.
2. Implement lock separation and explicit unknown semantics.
3. Add failing adaptive-router tests.
4. Add the optional routing strategy and adaptive provider router.
5. Update native source-of-truth documentation.
6. Run targeted AURA tests.
7. Run the full repository pytest suite.
8. Run relevant GitHub Actions checks.
9. Do not mark physical-device generation green without real-device evidence.

## Rollback

All implementation work will occur on a dedicated branch. The optional routing seam keeps existing `AuraSeed` behavior available, so rollback is a branch/commit revert rather than a data migration. No persistent schema is changed in this slice.

## Follow-on sequence

After this convergence slice is verified:

1. artifact cleanup and file-backed artifact handles;
2. crash/retry persistence;
3. Android thermal/power governor;
4. runtime/model/device-partitioned telemetry;
5. stronger model fingerprint/probe ladder;
6. complete-decode validation;
7. hardware-backed device evidence;
8. device-qualified OpenCL;
9. protected main with mandatory AURA CI.
