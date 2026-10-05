# AURA Runtime Convergence Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Converge LOLA AURA into one fail-closed execution path with cancellation-safe Android lifecycle handling, truthful unknown-resource semantics, execution-time adaptive provider binding, explicit production-admission provenance, and one canonical Android MNN generation ABI.

**Architecture:** Preserve `AuraSeed` as semantic job/state authority and keep its legacy deterministic provider behavior by default. Add a separate execution-time routing boundary in `ProviderRuntime` for adaptive engine-backed jobs, require explicit production admission for native MNN production execution, and designate `android/aura_mnn_native` as the only production generation ABI while `android/aura_native` becomes compatibility/introspection-only.

**Tech Stack:** Python 3.12, pytest 8.4.2, dataclasses/Protocol/threading, Android NDK C++17, CMake/Ninja, Alibaba MNN 3.6.1 pinned at `d407447ed56c4121a11ccbd266dc184ca1ead0c2`, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-runtime-convergence-design.md`

## Global Constraints

- Preserve existing `AuraSeed()` deterministic routing unless deferred adaptive binding is explicitly requested.
- Production selection must fail closed on unknown resource requirements; benchmark selection may explicitly allow unknowns.
- `MNNImageProvider` remains benchmark-only unless an accepted production-admission object derived from the attested-device verdict path is supplied.
- Generic telemetry `QualificationResult(status="QUALIFIED")` is never equivalent to physical-device production admission.
- No physical-device success may be claimed without real Android-device evidence.
- Canonical production generation source is `android/aura_mnn_native`; `android/aura_native` must not be treated as a second production generator.
- Keep MNN 3.6.1 pinned to commit `d407447ed56c4121a11ccbd266dc184ca1ead0c2`.
- Do not enable OpenCL production in this plan.
- Do not add thermal governor, persistence, hardware-attestation implementation, file-backed artifact transport, or video generation in this plan.
- Use TDD for every behavior change and commit each gate independently.

## Review Focus

1. **Cancel while idle or just after completion:** no-op for future work; never poison the next generation. Task 1.
2. **Close racing with active generation/cancel:** request cancellation first, avoid lock inversion, destroy exactly once. Task 1.
3. **Unknown benchmark metrics:** never win accidentally and never trigger `None`/`int` comparison errors. Task 2.
4. **Queued adaptive job with changed device/provider conditions:** bind from a fresh routing context immediately before `RUNNING`. Task 3.
5. **Incorrect production admission:** rejected verdict, wrong engine, wrong source, or missing evidence id fails closed. Task 4.

---

## File Structure

### New files

- `lola_aura_routing.py` — neutral routing contracts and deterministic routing-evidence helpers.
- `lola_aura_adaptive_router.py` — concrete adaptive router.
- `lola_aura_production_admission.py` — conversion from attested qualification verdicts into production-admission evidence.
- `tests/test_aura_routing.py` — routing contract/fingerprint tests.
- `tests/test_aura_adaptive_router.py` — adaptive routing and production-admission gate tests.
- `tests/test_aura_production_admission.py` — verdict-to-admission provenance tests.
- `android/aura_native/README.md` — compatibility/introspection-only notice.

### Modified files

- `lola_aura_android_native_host.py`
- `tests/test_aura_android_native_host.py`
- `lola_aura_engine_profile.py`
- `lola_aura_profile_estimator.py`
- `lola_aura_adaptive_selector.py`
- `tests/test_aura_engine_profile.py`
- `tests/test_aura_profile_estimator.py`
- `tests/test_aura_adaptive_selector.py`
- `tests/test_aura_adaptive_selection_flow.py`
- `lola_aura_seed.py`
- `lola_aura_episode_bridge.py`
- `lola_aura_provider_runtime.py`
- `tests/test_aura_seed.py`
- `tests/test_aura_episode_bridge.py`
- `tests/test_aura_provider_runtime.py`
- `lola_aura_mnn_provider.py`
- `tests/test_aura_mnn_provider.py`
- `android/aura_mnn_native/include/aura_mnn_native.h`
- `android/aura_mnn_native/src/aura_mnn_cpu_adapter.cpp`
- `android/aura_mnn_native/src/aura_mnn_native_stub.cpp`
- `android/aura_mnn_native/README.md`
- `.github/workflows/aura-mnn-native-build.yml`
- `tests/test_aura_mnn_source_pin.py`

---

### Task 1: C1 — Cancellation-Safe Android Native Host Lifecycle

**Files:**
- Modify: `lola_aura_android_native_host.py`
- Modify: `tests/test_aura_android_native_host.py`
- Modify: `android/aura_mnn_native/src/aura_mnn_cpu_adapter.cpp`

**Interfaces:**
- Consumes existing `NativeContextApi.create/generate/cancel/destroy/runtime_version`.
- Produces unchanged public `AndroidMNNNativeHost` API.
- Internal state: `_state_lock`, `_generation_lock`, `_generation_active`.

- [ ] **Step 1: Write failing threaded lifecycle tests**

Add:
- `test_cancel_reaches_native_while_generation_is_blocked`
- `test_cancel_while_idle_does_not_poison_next_generation`
- `test_late_cancel_after_generation_does_not_poison_next_generation`
- `test_close_cancels_active_generation_before_destroy`
- `test_close_destroy_is_exactly_once_under_cancel_race`

Use a blocking fake native API with `threading.Event`. Assert cancel is observed before generation is released, idle/late cancel cannot affect the next run, and destroy occurs once after the active native call exits.

- [ ] **Step 2: Run failing host tests**

Run: `python -m pytest tests/test_aura_android_native_host.py -q`

Expected: new concurrency tests FAIL on the current single-lock behavior.

- [ ] **Step 3: Split host locking**

Implement in `AndroidMNNNativeHost`:
- `_state_lock: RLock`
- `_generation_lock: Lock`
- `_generation_active: bool`

Invariant: no path may wait for `_generation_lock` while holding `_state_lock`.

`generate_image(...) -> int`:
1. validate model path;
2. acquire `_generation_lock`;
3. under `_state_lock`, reject closed state, ensure/snapshot handle, set active;
4. call native `generate` without `_state_lock`;
5. clear active under `_state_lock` in `finally`;
6. release `_generation_lock`.

`cancel() -> None`:
- under `_state_lock`, snapshot handle only if active;
- return immediately if no active generation;
- invoke native cancel outside `_state_lock`.

`close() -> None`:
- under `_state_lock`, mark closed first and snapshot active handle;
- if active, invoke native cancel outside `_state_lock`;
- wait on `_generation_lock`;
- under `_state_lock`, detach handle once;
- destroy detached handle outside `_state_lock`.

- [ ] **Step 4: Harden canonical native cancellation state**

In `aura_mnn_cpu_adapter.cpp`, add explicit active-run state so `aura_mnn_cancel(handle)` only affects an active generation. A late/idle cancel must not remain pending for a future run. Preserve `run_mutex` single-generation ownership and the `Diffusion::run` cooperative callback.

- [ ] **Step 5: Run targeted lifecycle tests**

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
- Modify: `tests/test_aura_profile_estimator.py`
- Modify: `tests/test_aura_adaptive_selector.py`
- Modify: `tests/test_aura_adaptive_selection_flow.py`

**Interfaces:**
- `EngineProfile.min_ram_mb: int | None`
- `EngineProfile.min_storage_mb: int | None`
- `EngineProfile.expected_startup_ms: int | None`
- `EngineProfile.expected_generation_ms: int | None`
- `profile_fits(profile, budget, capability, *, allow_unknown: bool = False) -> bool`
- Preserve `select_adaptive_engine(...) -> EngineCandidate` signature.

- [ ] **Step 1: Write failing unknown-resource tests**

Prove:
- production fitting rejects unknown RAM/storage;
- `allow_unknown=True` permits benchmark discovery;
- estimator emits `None` for RAM/storage/startup it cannot evidence;
- known benchmark latency/resources rank ahead of unknown values when priority/reliability/quality tie;
- hysteresis performs no arithmetic when either latency is unknown.

- [ ] **Step 2: Run failing resource/selector tests**

Run: `python -m pytest tests/test_aura_engine_profile.py tests/test_aura_profile_estimator.py tests/test_aura_adaptive_selector.py tests/test_aura_adaptive_selection_flow.py -q`

Expected: FAIL on current integer-only semantics.

- [ ] **Step 3: Make profile fields optional and fail closed by default**

Permit `None`; reject negative integers. In `profile_fits`, any unknown requirement needed to prove fit returns `False` unless `allow_unknown=True`.

- [ ] **Step 4: Update telemetry estimator**

`estimate_engine_profile(...) -> Optional[EngineProfile]` sets unevidenced RAM/storage/startup to `None` and preserves measured generation latency.

- [ ] **Step 5: Add deterministic optional-value ranking**

In `lola_aura_adaptive_selector.py`, add a private helper:

`_known_first(value: int | None) -> tuple[int, int]`

Required ordering:
- known `x` => `(0, x)`
- unknown => `(1, 0)`

Use it for optional latency/RAM/storage ranking so `None` is never directly compared with integers.

Benchmark mode calls `profile_fits(..., allow_unknown=True)`; production uses the default `False`.

Hysteresis applies only when both current/challenger latency are non-`None` and positive. Otherwise keep the currently eligible engine unless priority/reliability/quality already selected a superior challenger.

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
- Modify: `tests/test_aura_seed.py`
- Modify: `tests/test_aura_episode_bridge.py`
- Modify: `tests/test_aura_provider_runtime.py`

**Interfaces:**

`ProductionAdmission` in `lola_aura_routing.py`:
- `engine_id: str`
- `accepted: bool`
- `evidence_id: str`
- `source: str = "attested_device_qualification"`

`RoutingContext`:
- `device_budget: DeviceBudget | None`
- `candidates: tuple[EngineCandidate, ...]`
- `mode: SelectionMode`
- `current_engine_id: str | None`
- `production_admissions: Mapping[str, ProductionAdmission]`
- `require_production_admission: bool = False`

Deterministic evidence helpers in `lola_aura_routing.py`:
- `fingerprint_device_budget(budget: DeviceBudget | None) -> str`
- `fingerprint_engine_profile(profile: EngineProfile | None) -> str`
- `fingerprint_qualification(result: QualificationResult) -> str`

All use canonical JSON (`sort_keys=True`, compact separators) + SHA-256 over the exact dataclass fields relevant to routing.

`RoutingDecision`:
- `provider_id: str`
- `engine_id: str`
- `mode: SelectionMode`
- `capsule_fingerprint: str`
- `qualification_id: str`
- `admission_id: str`
- `profile_fingerprint: str`
- `device_budget_fingerprint: str`
- `fingerprint() -> str`

`ProviderRoutingStrategy` Protocol:
- `select(job, providers, context) -> RoutingDecision`

`AdaptiveProviderRouter.select(job, providers, context) -> RoutingDecision`

`AuraSeed.create_job(..., *, defer_provider_binding: bool = False) -> JobTicket`

`AuraEpisodeBridge.submit(..., *, defer_provider_binding: bool = False)`

`ProviderRuntime(..., routing_strategy: ProviderRoutingStrategy | None = None, routing_context_provider: Callable[[JobTicket], RoutingContext] | None = None)`

- [ ] **Step 1: Write routing fingerprint/admission validation tests**

Assert deterministic hashes; changing device budget/profile/qualification/admission changes the decision hash; accepted admission requires non-empty `evidence_id` and exact source `attested_device_qualification`.

- [ ] **Step 2: Write adaptive-router failing tests**

Cover capsule location/network/quality gates, candidate/provider identity, production admission, benchmark UNKNOWN admission, and deterministic selected provider mapping.

For `qualification_id`, router must use `fingerprint_qualification(selected.qualification)`.
For `profile_fingerprint`, use `fingerprint_engine_profile(selected.profile)`.
For `device_budget_fingerprint`, use `fingerprint_device_budget(context.device_budget)`.
For `admission_id`, use the selected accepted admission `evidence_id`, otherwise `""`.

- [ ] **Step 3: Implement neutral routing contracts**

`lola_aura_routing.py` must not import `AuraSeed`, `ProviderRuntime`, the concrete router, or attestation-verdict modules. Use protocols/forward typing to keep the boundary acyclic.

- [ ] **Step 4: Implement `AdaptiveProviderRouter`**

Gate order:
1. registered provider available/capable;
2. capsule location/network/quality;
3. candidate/provider identity;
4. production admission when `require_production_admission=True`;
5. `select_adaptive_engine(...)`;
6. immutable `RoutingDecision` with exact hashes above.

- [ ] **Step 5: Add deferred binding without ambiguous idempotency**

`JobTicket` gains `routing_decision_id: str | None = None`.

Default `AuraSeed.create_job(..., defer_provider_binding=False)` preserves current pre-bound deterministic behavior.

Deferred mode creates the same logical job with `provider_id=None`.

When an existing idempotent job is found, compare requested binding mode with the existing job:
- existing `provider_id is None` + requested deferred => return existing;
- existing `provider_id is not None` + requested pre-bound => return existing;
- conflicting modes => raise `ValueError("idempotent_job_binding_mode_mismatch")`.

Add `test_idempotent_job_rejects_binding_mode_mismatch` so the same semantic job cannot silently switch routing policy.

`AuraEpisodeBridge.submit` passes the flag through; queued event permits null provider id.

- [ ] **Step 6: Route immediately before `RUNNING`**

For queued jobs with `provider_id is None`, `ProviderRuntime.execute` must require both routing dependencies, fetch a fresh context, route, bind `job.provider_id` and `job.routing_decision_id=decision.fingerprint()`, then resolve the adapter. Only after successful binding may it transition to `RUNNING`.

Routing failure from QUEUED transitions to `BLOCKED`; adapter execution must not occur.

- [ ] **Step 7: Add TOCTOU regression**

Use a routing-context provider whose candidate availability changes after queueing. Assert execution binds the currently eligible provider using the fresh context.

- [ ] **Step 8: Run C3 tests**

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
- Create: `lola_aura_production_admission.py`
- Create: `tests/test_aura_production_admission.py`
- Modify: `lola_aura_mnn_provider.py`
- Modify: `tests/test_aura_mnn_provider.py`
- Test with existing: `lola_aura_attestation_verdict.py`, `tests/test_aura_attestation_verdict.py`

**Interfaces:**
- `production_admission_from_attested_verdict(engine_id: str, verdict: AttestedQualificationVerdict) -> ProductionAdmission`
- Preserve positional compatibility: `MNNProviderConfig(provider_id, model_path, probe, benchmark_mode=False, production_admission: ProductionAdmission | None = None)`.

- [ ] **Step 1: Write failing provenance tests**

Assert:
- accepted verdict => `ProductionAdmission(accepted=True, source="attested_device_qualification", evidence_id=verdict.attestation_sha256)`;
- rejected verdict => admission remains `accepted=False` even when hashes exist;
- blank engine id raises `ValueError`;
- accepted verdict with blank attestation hash raises `ValueError`.

- [ ] **Step 2: Write MNN mode-gate tests**

Cover:
- benchmark mode still requires benchmark-admitted probe;
- production mode without admission => `mnn_production_admission_required`;
- rejected admission => `mnn_production_admission_rejected`;
- wrong source => fail closed;
- admission engine mismatch => fail closed;
- accepted matching admission + admitted probe => adapter execution allowed.

- [ ] **Step 3: Run failing C4 tests**

Run: `python -m pytest tests/test_aura_production_admission.py tests/test_aura_mnn_provider.py tests/test_aura_attestation_verdict.py -q`

Expected: FAIL before provenance support exists.

- [ ] **Step 4: Implement verdict conversion in its own module**

`lola_aura_production_admission.py` imports the attestation verdict and neutral `ProductionAdmission`; `lola_aura_routing.py` remains independent of attestation modules.

- [ ] **Step 5: Extend `MNNProviderConfig` compatibly**

Append `production_admission` after `benchmark_mode` so existing fourth positional booleans remain valid.

- [ ] **Step 6: Implement explicit benchmark/production paths**

Benchmark path:
- `benchmark_mode=True`;
- `benchmark_admitted(probe)` required.

Production path:
- `benchmark_mode=False`;
- `benchmark_admitted(probe)` still required as structural readiness;
- production admission required;
- `accepted is True`;
- `source == "attested_device_qualification"`;
- admission engine matches provider id;
- non-empty evidence id.

Only after all mode-specific gates pass may the adapter execute.

- [ ] **Step 7: Run C4 tests**

Run: `python -m pytest tests/test_aura_production_admission.py tests/test_aura_mnn_provider.py tests/test_aura_mnn_runtime_e2e.py tests/test_aura_mnn_telemetry_qualification.py tests/test_aura_adaptive_router.py -q`

Expected: PASS; existing fixture flows remain explicitly benchmark mode.

- [ ] **Step 8: Commit C4**

```bash
git add lola_aura_production_admission.py lola_aura_mnn_provider.py tests/test_aura_production_admission.py tests/test_aura_mnn_provider.py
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
- Preserve integer-handle canonical create/generate/cancel/destroy/runtime-version functions.
- Add `#define AURA_MNN_ABI_VERSION 1`.
- Add `int32_t aura_mnn_abi_version(void)`.
- Add `const char* aura_mnn_backend_name(int64_t handle)`.
- Do not add tensor-introspection functions in this task.

- [ ] **Step 1: Write failing source/ABI contract tests**

Assert:
- canonical header uses integer handles;
- ABI version macro/function and backend-name function exist;
- canonical README no longer says the real adapter is unimplemented;
- compatibility README says `android/aura_native` is not production generation;
- compatibility README records pointer-vs-handle ABI incompatibility and the tensor-name ownership/lifetime warning.

- [ ] **Step 2: Run source contract test and verify failure**

Run: `python -m pytest tests/test_aura_mnn_source_pin.py -q`

Expected: FAIL on missing symbols/stale documentation.

- [ ] **Step 3: Add ABI version/backend identity**

Real CPU adapter:
- `aura_mnn_abi_version()` returns `1`;
- `aura_mnn_backend_name(handle)` returns static `"CPU"` for a live canonical context and static `"UNAVAILABLE"` for invalid handles.

Stub:
- same exported functions;
- ABI version `1`;
- backend `"UNAVAILABLE"`.

- [ ] **Step 4: Correct canonical README**

State accurately: pinned CPU diffusion adapter is implemented and native-build-proven; physical-device inference and production qualification remain separate and must not be inferred from compilation.

- [ ] **Step 5: Add compatibility-tree README**

Document compatibility/introspection-only status, raw-pointer ABI incompatibility, nonfunctional production generation, and prohibition on migrating borrowed tensor-name pointers without fixing ownership.

- [ ] **Step 6: Strengthen native workflow symbol proof**

Require exports:
- `aura_mnn_create`
- `aura_mnn_generate`
- `aura_mnn_cancel`
- `aura_mnn_destroy`
- `aura_mnn_runtime_version`
- `aura_mnn_abi_version`
- `aura_mnn_backend_name`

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
- No product-code changes unless verification exposes a defect; each repair requires its own regression test and commit before rerunning this gate.

**Interfaces:**
- Consumes C1–C5 outputs.
- Produces verification evidence only; does not grant physical-device qualification.

- [ ] **Step 1: Run all AURA tests**

Run: `python -m pytest tests/test_aura_*.py -q`

Expected: PASS.

- [ ] **Step 2: Run complete repository suite**

Run: `python -m pytest tests -q`

Expected: PASS. If the known observer-coverage failure from the current base still exists, capture the exact failure and compare base/head; do not call the branch fully green until required CI is repaired or the unrelated base failure is explicitly separated from AURA status.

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
  lola_aura_production_admission.py \
  lola_aura_seed.py \
  lola_aura_episode_bridge.py \
  lola_aura_provider_runtime.py \
  lola_aura_mnn_provider.py
```

Expected: exit code 0.

- [ ] **Step 4: Open implementation PR and inspect GitHub Actions job logs**

Required evidence:
- Python/full-test workflow applicable to the branch;
- AURA MNN Native Build Proof for native/workflow changes.

Do not rely on combined status alone; inspect job steps/logs.

- [ ] **Step 5: Verify native build proof**

Expected:
- exact MNN pin verified;
- Android `arm64-v8a` configure succeeds;
- `aura_mnn_native` compiles/links;
- all seven canonical exports are present.

- [ ] **Step 6: Review branch diff for scope**

No thermal governor, OpenCL production, persistence, artifact-transport redesign, hardware-attestation implementation, or video-generation changes.

- [ ] **Step 7: Final gate classification**

- C1 cancellation lifecycle: GREEN only with threaded tests passing.
- C2 resource truth: GREEN only with production unknowns failing closed.
- C3 routing authority: GREEN only with execution-time/TOCTOU tests passing.
- C4 admission separation: GREEN only with benchmark-vs-production gates passing.
- C5 native convergence: GREEN only with source tests + native Action passing.
- Physical-device production MNN: YELLOW until a separate real-device proof exists.

---

## Expected Commit Sequence

1. `fix(aura): make native cancellation lifecycle safe`
2. `fix(aura): fail closed on unknown engine resources`
3. `feat(aura): bind adaptive providers at execution time`
4. `feat(aura): separate benchmark qualification from production admission`
5. `refactor(aura): establish canonical MNN native ABI`
6. Any verification repair commit names the exact regression repaired.

## Completion Definition

The plan is complete when C1–C5 are independently green under targeted tests, the complete repository suite and relevant GitHub Actions have fresh evidence, the branch diff matches the approved spec, and physical-device MNN production remains YELLOW unless actual device proof is performed separately.
