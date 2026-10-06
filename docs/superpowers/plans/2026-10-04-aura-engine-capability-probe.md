# AURA Engine Capability Probe Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a cheap, fail-closed preflight probe that determines whether a concrete local image backend is structurally ready for AURA BENCHMARK execution without loading the full model or pretending that runtime presence proves generation quality.

**Architecture:** `EngineProbeConfig -> EngineCapabilityProbe -> ProbeResult -> benchmark admission`. The probe checks bounded structural evidence only: runtime presence, model path/file footprint, architecture, optional backend/version evidence, and explicitly detectable accelerator state. It does not generate images, load the full model, download anything, inspect prompts, or modify AURA verification/qualification authority.

**Tech Stack:** Python stdlib (`dataclasses`, `enum`, `pathlib`, `platform`, `shutil`, `subprocess`, `time`), existing AURA benchmark/qualification layers, pytest.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-engine-capability-probe.md`

## Global Constraints
- Probe status is `READY_FOR_BENCHMARK`, `PROBE_BLOCKED`, or `UNPROBED`/unknown as defined by the spec.
- Runtime/model absence blocks benchmark admission when configured as required.
- CPU architecture is observed, not interpreted as proof of GPU/OpenCL support.
- Accelerator state is `AVAILABLE`, `UNAVAILABLE`, or `UNKNOWN`; UNKNOWN must never be promoted to AVAILABLE by inference.
- No full model load, image generation, network access, model download, prompt/reference inspection, recursive filesystem scan, or environment dump.
- Subprocess probes use argv + `shell=False`, bounded timeout, bounded stdout/stderr, and no user-controlled shell interpolation.
- Probe cache is keyed by engine/config/model identity and invalidated by relevant file/config fingerprint changes.
- Probe failure cannot mark an engine QUALIFIED; qualification remains downstream and evidence-based.
- Full repository pytest is the final regression gate.

## File Structure
- Create `lola_aura_engine_probe.py`: contracts, structural probe, bounded command probe, cache/fingerprint helpers.
- Create `tests/test_aura_engine_probe.py`: unit coverage for presence, accelerator unknown, timeout, malformed result, path constraints, cache invalidation.
- Create `tests/test_aura_engine_probe_flow.py`: integration proof from probe admission into BENCHMARK-mode adaptive selection without production promotion.
- Modify `docs/AURA_SEED.md` only if current documentation needs the new preflight stage documented.

---

### Task 1: Probe contracts and structural evidence

**Files:**
- Create: `lola_aura_engine_probe.py`
- Test: `tests/test_aura_engine_probe.py`

- [ ] Write failing tests for immutable `EngineProbeConfig`, `ProbeResult`, and accelerator tri-state.
- [ ] Write failing tests: required runtime missing -> `PROBE_BLOCKED`; required model missing -> `PROBE_BLOCKED`; present runtime/model -> structurally ready without claiming accelerator availability.
- [ ] Run `pytest tests/test_aura_engine_probe.py -q`; verify RED.
- [ ] Implement minimal enums/dataclasses and bounded file-presence/model-size checks.
- [ ] Use `platform.machine()` only as architecture evidence; do not map architecture to GPU capability.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add AURA engine structural capability probe`.

### Task 2: Safe optional command/backend probe

**Files:**
- Modify: `lola_aura_engine_probe.py`
- Modify: `tests/test_aura_engine_probe.py`

- [ ] Write failing test for argv-only version/backend command returning a bounded normalized result.
- [ ] Write failing timeout test; timeout must produce bounded probe evidence and never hang admission.
- [ ] Write failing malformed-output test; malformed accelerator/backend claims become UNKNOWN or BLOCKED according to configured requirement, never AVAILABLE by default.
- [ ] Implement `subprocess.run(..., shell=False, timeout=...)` with bounded diagnostics.
- [ ] Ensure command probe cannot mutate qualification or ProviderRuntime state.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add bounded AURA backend command probe`.

### Task 3: Fingerprint and cache invalidation

**Files:**
- Modify: `lola_aura_engine_probe.py`
- Modify: `tests/test_aura_engine_probe.py`

- [ ] Write failing test: unchanged engine/model/config fingerprint may reuse cached probe result.
- [ ] Write failing tests: model size/mtime change, runtime identity change, backend requirement change, or probe schema change invalidates cache.
- [ ] Implement a compact deterministic fingerprint from normalized configuration plus bounded file metadata; do not hash multi-GB model contents.
- [ ] Keep cache in-memory initially; persistent cache is deferred until format/lifecycle is proven.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: cache AURA engine probes by structural fingerprint`.

### Task 4: Benchmark admission integration

**Files:**
- Create: `tests/test_aura_engine_probe_flow.py`
- Modify: `lola_aura_engine_probe.py` only if a small admission helper is needed.

- [ ] Write failing integration test: `PROBE_BLOCKED` candidate cannot enter BENCHMARK selection.
- [ ] Write failing integration test: `READY_FOR_BENCHMARK` + UNKNOWN qualification may enter explicit BENCHMARK mode.
- [ ] Write negative proof: the same UNKNOWN candidate remains excluded from PRODUCTION even after successful probe.
- [ ] Implement a narrow `benchmark_admitted(result)` helper or equivalent; do not weaken adaptive selector production gates.
- [ ] Run probe + adaptive-selector tests; require GREEN.
- [ ] Commit `feat: gate AURA benchmark candidates with capability probe`.

### Task 5: Concrete MNN probe profile without model binding

**Files:**
- Create: `lola_aura_mnn_probe.py`
- Test: `tests/test_aura_mnn_probe.py`

- [ ] Define an MNN probe adapter/config that can check configured runtime/library path, model/package path, architecture, and optional explicitly supplied backend probe command.
- [ ] Test that Android/ARM64 alone leaves OpenCL state UNKNOWN.
- [ ] Test that missing MNN runtime/model blocks benchmark admission.
- [ ] Test that explicit validated backend evidence may report AVAILABLE/UNAVAILABLE without loading a diffusion model.
- [ ] Do not download MNN/model files and do not introduce a hard-coded model URL/version.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add MNN preflight probe profile for AURA`.

### Task 6: Regression and CI gate

**Files:**
- Modify documentation only if needed: `docs/AURA_SEED.md`

- [ ] Run `pytest tests/test_aura_engine_probe.py tests/test_aura_engine_probe_flow.py tests/test_aura_mnn_probe.py -q`.
- [ ] Run adaptive selector, qualification, profile, telemetry, local-provider, and validator test groups.
- [ ] Run `pytest -q`; require zero failures.
- [ ] Open PR against `main`.
- [ ] Inspect actual GitHub Actions jobs/logs; do not call the PR green while jobs are queued/running.
- [ ] On failure use `FAIL -> EVIDENCE -> ROOT CAUSE -> FIX -> RETRY -> VERIFY`; never weaken fail-closed/UNKNOWN tests merely to obtain green.
- [ ] After merge, verify merge-commit CI before adding the real MNN diffusion execution adapter.
