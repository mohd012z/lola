# AURA Runtime Convergence Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Converge LOLA AURA into one fail-closed execution path with cancellation-safe Android lifecycle handling, truthful unknown-resource semantics, execution-time adaptive provider binding, explicit production-admission provenance, and one canonical Android MNN generation ABI.

**Architecture:** Preserve `AuraSeed` as semantic job/state authority and keep its legacy deterministic provider behavior by default. Add a separate execution-time routing boundary in `ProviderRuntime` for adaptive engine-backed jobs, require explicit production admission for native MNN production execution, and designate `android/aura_mnn_native` as the only production generation ABI while the older `android/aura_native` tree becomes compatibility/introspection-only.

**Tech Stack:** Python 3.12, pytest 8.4.2, dataclasses/Protocol/threading, Android NDK C++17, CMake/Ninja, Alibaba MNN 3.6.1 pinned at `d407447ed56c4121a11ccbd266dc184ca1ead0c2`, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-runtime-convergence-design.md`

## Global Constraints

- Preserve `AuraSeed()` legacy deterministic routing unless adaptive execution is explicitly requested.
- Production selection must fail closed on unknown resource requirements; benchmark selection may explicitly allow unknowns.
- `MNNImageProvider` remains benchmark-only unless an accepted production-admission object is supplied.
- No generic telemetry `QualificationResult(status="QUALIFIED")` may be treated as physical-device production admission.
- No physical-device success may be claimed without real Android-device evidence.
- Canonical production generation source is `android/aura_mnn_native`; `android/aura_native` must not be treated as a second production generator.
- Keep MNN 3.6.1 pinned to commit `d407447ed56c4121a11ccbd266dc184ca1ead0c2`.
- Do not enable OpenCL production in this plan.
- Do not add thermal governor, persistence, hardware attestation implementation, file-backed artifact transport, or video generation in this plan.
- Use TDD for each behavior change and commit each task independently.

## Review Focus

1. **Cancel while idle:** must be a no-op and must not cancel the next generation; covered in Task 1.
2. **Close racing with active generation:** must request cancellation first, wait safely, and destroy exactly once; covered in Task 1.
3. **Unknown benchmark metrics:** must never win ranking accidentally or cause `None`/`int` comparison errors; covered in Task 2.
4. **Queued adaptive job with stale provider conditions:** provider binding must be re-evaluated immediately before `RUNNING`; covered in Task 3.
5. **Forged/incorrect production admission:** engine mismatch, rejected verdict, or missing evidence id must fail closed; covered in Task 4.

---

## File Structure

### New files

- `lola_aura_routing.py` — neutral routing contracts: `RoutingContext`, `RoutingDecision`, `ProductionAdmission`, `ProviderRoutingStrategy`.
- `lola_aura_adaptive_router.py` — concrete adaptive engine router that combines capsule gates, engine candidates, device budget, selector mode, and production-admission policy.
- `tests/test_aura_routing.py` — routing contract/fingerprint/admission tests.
- `tests/test_aura_adaptive_router.py` — adaptive routing and fail-closed production-admission tests.
- `android/aura_native/README.md` — compatibility/introspection-only notice and migration boundary.

### Modified files

- `lola_aura_android_native_host.py` — split state/generation locking and fix cancellation/close lifecycle.
- `tests/test_aura_android_native_host.py` — threaded race regressions.
- `lola_aura_engine_profile.py` — explicit optional resource/latency evidence and `allow_unknown` fitting.
- `lola_aura_profile_estimator.py` — emit `None` for unevidenced dimensions.
- `lola_aura_adaptive_selector.py` — benchmark unknown handling, deterministic ranking, safe hysteresis.
- `tests/test_aura_engine_profile.py` — fail-closed unknown-resource tests.
- `tests/test_aura_adaptive_selector.py` — unknown ranking/hysteresis tests.
- `tests/test_aura_adaptive_selection_flow.py` — measured-flow expectations with explicit unknown semantics.
- `lola_aura_seed.py` — allow explicitly deferred provider binding while preserving default behavior.
- `lola_aura_episode_bridge.py` — pass through deferred-binding intent and preserve audit events.
- `lola_aura_provider_runtime.py` — perform routing immediately before `RUNNING` for unbound jobs and persist decision identity on the job.
- `tests/test_aura_provider_runtime.py` — execution-time binding/TOCTOU regressions.
- `lola_aura_mnn_provider.py` — add explicit production-admission path without weakening benchmark checks.
- `tests/test_aura_mnn_provider.py` — production-admission provenance tests.
- `android/aura_mnn_native/include/aura_mnn_native.h` — explicit ABI version/backend identity functions.
- `android/aura_mnn_native/src/aura_mnn_cpu_adapter.cpp` — implement canonical ABI version/backend identity and safe cancellation semantics.
- `android/aura_mnn_native/src/aura_mnn_native_stub.cpp` — mirror new ABI symbols fail-closed.
- `android/aura_mnn_native/README.md` — correct stale real-adapter status and declare canonical generation ownership.
- `.github/workflows/aura-mnn-native-build.yml` — verify canonical ABI/version/backend symbols.
- `tests/test_aura_mnn_source_pin.py` — source-of-truth and ABI contract assertions.

---

### Task 1: C1 — Cancellation-Safe Android Native Host Lifecycle

**Files:**
- Modify: `lola_aura_android_native_host.py`
- Modify: `tests/test_aura_android_native_host.py`
- Modify: `android/aura_mnn_native/src/aura_mnn_cpu_adapter.cpp`

**Interfaces:**
- Consumes: existing `NativeContextApi.create/generate/cancel/destroy/runtime_version` contract.
- Produces: unchanged public `AndroidMNNNativeHost` API; internally uses `_state_lock`, `_generation_lock`, and explicit active-generation tracking.

- [ ] **Step 1: Write failing threaded cancellation tests**

Add tests named:
- `test_cancel_reaches_native_while_generation_is_blocked`
- `test_cancel_while_idle_does_not_poison_next_generation`
- `test_close_cancels_active_generation_before_destroy`
- `test_close_destroy_is_exactly_once_under_race`

Use a blocking fake API with `threading.Event`; assert cancel is observed before the generation release event is set, idle cancel records no native cancel, and destroy occurs only after generation exits.

- [ ] **Step 2: Run the host test file and verify the new tests fail**

Run: `python -m pytest tests/test_aura_android_native_host.py -q`

Expected: new race tests FAIL against the current single-lock implementation.

- [ ] **Step 3: Implement lock separation in `AndroidMNNNativeHost`**

Keep public signatures unchanged. Add:
- `_state_lock: RLock`
- `_generation_lock: Lock | RLock`
- `_generation_active: bool`

Required lock rule: no code may wait on `_generation_lock` while holding `_state_lock`.

`generate_image(...) -> int` must acquire `_generation_lock`, create/snapshot the live handle under `_state_lock`, mark active, call native generation without `_state_lock`, and clear active state in `finally`.

`cancel() -> None` must only invoke native cancel when a generation is active.

`close() -> None` must mark closed first, request active cancellation before waiting for `_generation_lock`, then destroy the detached handle exactly once.

- [ ] **Step 4: Harden canonical C++ cancellation semantics**

In `aura_mnn_cpu_adapter.cpp`, ensure a stale idle/late cancel cannot cause a future generation to return `AURA_MNN_ERR_CANCEL_REQUESTED`. Preserve cooperative cancellation during an active `Diffusion::run` and preserve one-generation-at-a-time `run_mutex` ownership.

- [ ] **Step 5: Run targeted tests**

Run: `python -m pytest tests/test_aura_android_native_host.py tests/test_aura_android_jni_bridge.py -q`

Expected: PASS.

- [ ] **Step 6: Commit C1**

```bash
git add lola_aura_android_native_host.py tests/test_aura_android_native_host.py android/aura_mnn_native/src/aura_mnn_cpu_adapter.cpp
git commit -m "fix(aura): make native cancellation lifecycle safe"
```

---

### Task 2: C2 — Truthful Unknown Resource Semantics

**Files:**
- Modify: `lola_aura_engine_profile.py`
- Modify: `lola_aura_profile_estimator.py`
- Modify: `lola_aura_adaptive_selector.py`
- Modify: `tests/test_aura_engine_profile.py`
- Modify: `tests/test_aura_adaptive_selector.py`
- Modify: `tests/test_aura_adaptive_selection_flow.py`

**Interfaces:**
- Produces `EngineProfile` fields:
  - `min_ram_mb: int | None`
  - `min_storage_mb: int | None`
  - `expected_startup_ms: int | None`
  - `expected_generation_ms: int | None`
- Produces `profile_fits(profile, budget, capability, *, allow_unknown: bool = False) -> bool`.
- Preserves `select_adaptive_engine(...) -> EngineCandidate` public signature.

- [ ] **Step 1: Write failing unknown-resource tests**

Add assertions that:
- production `profile_fits` rejects `None` RAM/storage requirements;
- `allow_unknown=True` admits them for benchmark discovery;
- estimator returns `None` for RAM/storage/startup when telemetry cannot evidence them;
- benchmark ranking places known latency/resource values ahead of unknown values when higher-order ranking fields tie;
- hysteresis never performs arithmetic when either latency is unknown.

- [ ] **Step 2: Run resource/selector tests and verify failure**

Run: `python -m pytest tests/test_aura_engine_profile.py tests/test_aura_adaptive_selector.py tests/test_aura_adaptive_selection_flow.py -q`

Expected: FAIL on current integer-only semantics.

- [ ] **Step 3: Update `EngineProfile` validation and fitting**

Change the four resource/latency fields to `int | None`; reject negative integers but permit `None`.

Implement:

`profile_fits(profile: EngineProfile, budget: DeviceBudget, capability: str, *, allow_unknown: bool = False) -> bool`

Production default `allow_unknown=False` must reject an unknown requirement that is needed to establish fit. Benchmark callers opt in explicitly.

- [ ] **Step 4: Update telemetry profile estimation**

`estimate_engine_profile(...) -> Optional[EngineProfile]` must emit `None` for unevidenced RAM/storage/startup values and keep measured generation latency.

- [ ] **Step 5: Make adaptive ranking/hysteresis `None`-safe**

In benchmark mode call `profile_fits(..., allow_unknown=True)`; production uses `False`.

Normalize optional ranking fields so known values sort before unknown values after priority/reliability/quality. Apply latency hysteresis only when both current and challenger latencies are known and positive; otherwise retain the currently eligible engine unless an earlier ranking dimension already makes the challenger superior.

- [ ] **Step 6: Run targeted tests**

Run: `python -m pytest tests/test_aura_engine_profile.py tests/test_aura_profile_estimator.py tests/test_aura_adaptive_selector.py tests/test_aura_adaptive_selection_flow.py -q`

Expected: PASS.

- [ ] **Step 7: Commit C2**

```bash
git add lola_aura_engine_profile.py lola_aura_profile_estimator.py lola_aura_adaptive_selector.py tests/test_aura_engine_profile.py tests/test_aura_profile_estimator.py tests/test_aura_adaptive_selector.py tests/test_aura_adaptive_selection_flow.py
git commit -m "fix(aura): fail closed on unknown engine resources"
```

---

### Task 3: C3 — Execution-Time Adaptive Routing Authority

**Files:**
- Create: `lola_aura_routing.py`
- Create: `lola_aura_adaptive_router.py`
- Create: `tests/test_aura_routing.py`
- Create: `tests/test_aura_adaptive_router.py`
- Modify: `lola_aura_seed.py`
- Modify: `lola_aura_episode_bridge.py`
- Modify: `lola_aura_provider_runtime.py`
- Modify: `tests/test_aura_provider_runtime.py`

**Interfaces:**
- `RoutingContext(device_budget: DeviceBudget | None, candidates: tuple[EngineCandidate, ...], mode: SelectionMode, current_engine_id: str | None, production_admissions: Mapping[str, ProductionAdmission], require_production_admission: bool)`
- `RoutingDecision(provider_id: str, engine_id: str, mode: SelectionMode, capsule_fingerprint: str, qualification_id: str, admission_id: str, profile_fingerprint: str, device_budget_fingerprint: str)` with `fingerprint() -> str`.
- `ProductionAdmission(engine_id: str, accepted: bool, evidence_id: str, source: str = "attested_device_qualification")`.
- `ProviderRoutingStrategy` Protocol: `select(job, providers, context) -> RoutingDecision`.
- `AdaptiveProviderRouter.select(job, providers, context) -> RoutingDecision`.
- `AuraSeed.create_job(..., *, defer_provider_binding: bool = False) -> JobTicket`.
- `AuraEpisodeBridge.submit(..., *, defer_provider_binding: bool = False)`.
- `ProviderRuntime(..., routing_strategy: ProviderRoutingStrategy | None = None, routing_context_provider: Callable[[JobTicket], RoutingContext] | None = None)`.

- [ ] **Step 1: Write routing contract/fingerprint tests**

Tests must prove canonical fingerprints are deterministic, changed device budget/profile/admission changes the decision fingerprint, and invalid accepted admission without an evidence id is rejected.

- [ ] **Step 2: Write adaptive-router failing tests**

Cover:
- capsule location gate excludes otherwise better candidates;
- capsule network gate excludes REMOTE when network is disallowed;
- unqualified candidate is rejected in production;
- production admission mismatch/rejection/missing evidence fails closed when required;
- benchmark mode may route an UNKNOWN candidate when selector rules allow it;
- selected `engine_id` must map to the same registered `provider_id`.

- [ ] **Step 3: Implement neutral routing contracts**

Create `lola_aura_routing.py` without importing `AuraSeed` or concrete router implementations. Use protocols/forward typing so `lola_aura_seed.py` never imports the adaptive router and no import cycle is introduced.

- [ ] **Step 4: Implement `AdaptiveProviderRouter`**

Apply gates in this order:
1. registered provider availability/capability;
2. capsule location/network/quality gates;
3. candidate/provider identity match;
4. optional production-admission gate;
5. `select_adaptive_engine(...)`;
6. immutable `RoutingDecision` creation.

- [ ] **Step 5: Add deferred provider binding without changing default job behavior**

`AuraSeed.create_job(..., defer_provider_binding=False)` must preserve the existing immediate deterministic selection path.

When `True`, create the same idempotent logical job but leave `provider_id=None` and `routing_decision_id=None` until execution.

Add `routing_decision_id: str | None = None` to `JobTicket`.

`AuraEpisodeBridge.submit` must pass the flag through and queue-event payload must tolerate a null provider id.

- [ ] **Step 6: Route immediately before `RUNNING` in `ProviderRuntime.execute`**

If a queued job has `provider_id is None`, require both routing dependencies, obtain a fresh `RoutingContext`, call the strategy, bind `job.provider_id` and `job.routing_decision_id`, then resolve the adapter. Only after successful binding may the runtime transition to `RUNNING`.

If routing fails, transition to `BLOCKED` with a bounded routing reason; do not execute an adapter.

- [ ] **Step 7: Add TOCTOU regression**

Create a context provider whose candidate availability changes after queueing. Assert execution uses the fresh context and binds the currently eligible provider, not a queue-time assumption.

- [ ] **Step 8: Run routing/runtime tests**

Run: `python -m pytest tests/test_aura_routing.py tests/test_aura_adaptive_router.py tests/test_aura_seed.py tests/test_aura_episode_bridge.py tests/test_aura_provider_runtime.py -q`

Expected: PASS.

- [ ] **Step 9: Commit C3**

```bash
git add lola_aura_routing.py lola_aura_adaptive_router.py lola_aura_seed.py lola_aura_episode_bridge.py lola_aura_provider_runtime.py tests/test_aura_routing.py tests/test_aura_adaptive_router.py tests/test_aura_seed.py tests/test_aura_episode_bridge.py tests/test_aura_provider_runtime.py
git commit -m "feat(aura): bind adaptive providers at execution time"
```

---

### Task 4: C4 — Production Admission Provenance and MNN Mode Gate

**Files:**
- Modify: `lola_aura_routing.py`
- Modify: `lola_aura_mnn_provider.py`
- Modify: `tests/test_aura_routing.py`
- Modify: `tests/test_aura_mnn_provider.py`
- Test with existing: `lola_aura_attestation_verdict.py`, `tests/test_aura_attestation_verdict.py`

**Interfaces:**
- Add `ProductionAdmission.from_attested_verdict(engine_id: str, verdict: AttestedQualificationVerdict) -> ProductionAdmission`.
- Keep `MNNProviderConfig(provider_id, model_path, probe, benchmark_mode=False, production_admission: ProductionAdmission | None = None)` positional compatibility for existing callers.

- [ ] **Step 1: Write failing admission provenance tests**

Cover:
- accepted attested verdict produces accepted admission with evidence id equal to `attestation_sha256`;
- rejected verdict produces rejected admission;
- provider in benchmark mode still requires benchmark-admitted probe;
- provider outside benchmark mode with no admission fails `mnn_production_admission_required`;
- rejected admission fails closed;
- admission engine id must equal provider id;
- accepted matching admission plus admitted structural probe permits execution.

- [ ] **Step 2: Run MNN provider/admission tests and verify failure**

Run: `python -m pytest tests/test_aura_routing.py tests/test_aura_mnn_provider.py tests/test_aura_attestation_verdict.py -q`

Expected: FAIL before provenance support exists.

- [ ] **Step 3: Implement admission conversion**

`ProductionAdmission.from_attested_verdict(...)` must not reinterpret a rejected verdict as accepted. Require a non-empty attestation hash for accepted admission evidence.

- [ ] **Step 4: Extend `MNNProviderConfig` compatibly**

Append `production_admission` after existing fields so current positional construction with the fourth `benchmark_mode` boolean remains valid.

- [ ] **Step 5: Implement two explicit execution paths in `MNNImageProvider.execute`**

Benchmark path:
- `benchmark_mode=True`;
- structural probe must be benchmark-admitted.

Production path:
- `benchmark_mode=False`;
- structural probe must still be admitted;
- accepted production admission must exist;
- admission `engine_id` must match `provider_id`;
- evidence id must be non-empty.

Both paths call the same adapter only after their gates pass.

- [ ] **Step 6: Run MNN routing/provider tests**

Run: `python -m pytest tests/test_aura_mnn_provider.py tests/test_aura_mnn_runtime_e2e.py tests/test_aura_mnn_telemetry_qualification.py tests/test_aura_adaptive_router.py -q`

Expected: PASS, with existing benchmark fixtures remaining benchmark mode.

- [ ] **Step 7: Commit C4**

```bash
git add lola_aura_routing.py lola_aura_mnn_provider.py tests/test_aura_routing.py tests/test_aura_mnn_provider.py
git commit -m "feat(aura): separate benchmark qualification from production admission"
```

---

### Task 5: C5 — Canonical Native ABI and Source-of-Truth Convergence

**Files:**
- Modify: `android/aura_mnn_native/include/aura_mnn_native.h`
- Modify: `android/aura_mnn_native/src/aura_mnn_cpu_adapter.cpp`
- Modify: `android/aura_mnn_native/src/aura_mnn_native_stub.cpp`
- Modify: `android/aura_mnn_native/README.md`
- Create: `android/aura_native/README.md`
- Modify: `.github/workflows/aura-mnn-native-build.yml`
- Modify: `tests/test_aura_mnn_source_pin.py`

**Interfaces:**
- Preserve existing canonical integer-handle ABI functions.
- Add `#define AURA_MNN_ABI_VERSION 1`.
- Add `int32_t aura_mnn_abi_version(void)`.
- Add `const char* aura_mnn_backend_name(int64_t handle)`.
- Do not add tensor-introspection functions in this task.

- [ ] **Step 1: Write failing source/ABI contract tests**

Extend `tests/test_aura_mnn_source_pin.py` to assert:
- canonical header declares integer-handle create/generate/cancel/destroy;
- canonical header declares `AURA_MNN_ABI_VERSION 1`, `aura_mnn_abi_version`, and `aura_mnn_backend_name`;
- canonical README no longer claims the real adapter is unimplemented;
- compatibility README states `android/aura_native` is not the production generation ABI;
- compatibility README records the raw-pointer vs integer-handle incompatibility and warns not to copy borrowed tensor-name pointers into canonical code.

- [ ] **Step 2: Run source contract test and verify failure**

Run: `python -m pytest tests/test_aura_mnn_source_pin.py -q`

Expected: FAIL on stale docs/missing symbols.

- [ ] **Step 3: Add ABI version/backend identity to canonical header and implementations**

Real CPU adapter:
- `aura_mnn_abi_version()` returns `1`;
- `aura_mnn_backend_name(handle)` returns `"CPU"` for a live canonical context and `"UNAVAILABLE"` for an invalid handle.

Stub:
- exposes the same functions;
- version returns `1`;
- backend returns `"UNAVAILABLE"`.

- [ ] **Step 4: Correct canonical documentation**

Rewrite the status section of `android/aura_mnn_native/README.md` to state that the pinned CPU diffusion adapter is implemented and build-proven, while physical-device inference/production qualification remains separately unproven unless device evidence exists.

- [ ] **Step 5: Add compatibility-tree notice**

Create `android/aura_native/README.md` documenting:
- compatibility/introspection-only status;
- its raw-pointer ABI is incompatible with canonical integer handles;
- its current `aura_mnn_generate` is not production generation;
- tensor introspection ideas may be migrated only after fixing ownership/lifetime semantics.

- [ ] **Step 6: Strengthen native GitHub Actions symbol proof**

Update `.github/workflows/aura-mnn-native-build.yml` symbol loop to require `aura_mnn_abi_version` and `aura_mnn_backend_name` in addition to the five existing symbols.

- [ ] **Step 7: Run source-level tests**

Run: `python -m pytest tests/test_aura_mnn_source_pin.py tests/test_aura_mnn_contract.py -q`

Expected: PASS.

- [ ] **Step 8: Commit C5**

```bash
git add android/aura_mnn_native android/aura_native/README.md .github/workflows/aura-mnn-native-build.yml tests/test_aura_mnn_source_pin.py
git commit -m "refactor(aura): establish canonical MNN native ABI"
```

---

### Task 6: Whole-Branch Verification and Regression Gate

**Files:**
- No product-code changes unless a failing verification reveals a defect; any repair must receive its own test and commit before rerunning this task.

**Interfaces:**
- Consumes all C1–C5 outputs.
- Produces verification evidence only; does not claim physical-device qualification.

- [ ] **Step 1: Run targeted AURA suite**

Run:

```bash
python -m pytest tests/test_aura_*.py -q
```

Expected: all AURA Python tests PASS.

- [ ] **Step 2: Run complete repository suite**

Run:

```bash
python -m pytest tests -q
```

Expected: PASS. If a pre-existing unrelated workflow-coverage failure remains, isolate it with exact failing test/log evidence; do not call the branch green until repository-required checks are understood and either repaired or explicitly proven unrelated by current base-vs-head comparison.

- [ ] **Step 3: Compile changed Python modules**

Run:

```bash
python -m py_compile \
  lola_aura_android_native_host.py \
  lola_aura_engine_profile.py \
  lola_aura_profile_estimator.py \
  lola_aura_adaptive_selector.py \
  lola_aura_routing.py \
  lola_aura_adaptive_router.py \
  lola_aura_seed.py \
  lola_aura_episode_bridge.py \
  lola_aura_provider_runtime.py \
  lola_aura_mnn_provider.py
```

Expected: exit code 0.

- [ ] **Step 4: Open a PR from the implementation branch and inspect Actions**

Required checks:
- full Python/Bot Health test job;
- AURA MNN Native Build Proof when native paths/workflow changed.

Inspect job steps/logs, not only combined commit status.

- [ ] **Step 5: Verify native build proof**

Expected GitHub Actions evidence:
- pinned MNN revision exact match;
- Android `arm64-v8a` CMake configure succeeds;
- `aura_mnn_native` compiles/links;
- exported symbols include create/generate/cancel/destroy/runtime_version/abi_version/backend_name.

- [ ] **Step 6: Perform branch diff review**

Verify no scope creep into thermal governor, OpenCL production, persistence, artifact transport, hardware attestation implementation, or video generation.

- [ ] **Step 7: Final status classification**

Only classify:
- C1 cancellation lifecycle: GREEN if threaded tests pass;
- C2 resource truth: GREEN if production unknowns fail closed and selector tests pass;
- C3 routing authority: GREEN if execution-time binding/TOCTOU tests pass;
- C4 admission separation: GREEN if benchmark vs production gates pass;
- C5 native convergence: GREEN if source contract + native Action pass;
- physical-device production MNN: YELLOW until real-device proof exists.

Do not convert physical-device status to GREEN from CI compilation alone.

---

## Expected Commit Sequence

1. `fix(aura): make native cancellation lifecycle safe`
2. `fix(aura): fail closed on unknown engine resources`
3. `feat(aura): bind adaptive providers at execution time`
4. `feat(aura): separate benchmark qualification from production admission`
5. `refactor(aura): establish canonical MNN native ABI`
6. Any verification repair commit must name the exact regression it fixes.

## Completion Definition

This plan is complete when C1–C5 are independently green under their targeted tests, the full repository suite and relevant GitHub Actions have fresh passing evidence, the implementation diff matches the approved spec, and the report still marks physical-device MNN production as YELLOW unless an actual device proof was performed separately.
