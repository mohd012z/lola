# AURA Measured Runtime Telemetry Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Gather bounded, privacy-safe runtime measurements from real AURA image-engine executions and derive conservative engine profiles from evidence instead of guessed resource numbers.

**Architecture:** A stdlib-first DeviceProbe produces optional resource snapshots; a bounded TelemetryStore records compact execution samples and rolling aggregates; a ProfileEstimator creates measured EngineProfile values only after enough successful evidence. Telemetry wraps execution but is non-authoritative and must never alter provider validation or CognitiveEpisode outcomes.

**Tech Stack:** Python stdlib (`time`, `shutil`, `dataclasses`, `collections`, `json`), existing AURA engine-profile/provider/runtime modules, pytest.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-runtime-telemetry.md`

## Global Constraints
- No prompt text, image bytes, credentials, environment dumps, or user identifiers in telemetry.
- Default recent-sample ring: 32 samples per engine/capability.
- Minimum successful samples for adaptive profile: 3.
- Unknown measurements remain unknown; do not invent RAM/model-footprint/quality values.
- Telemetry failure cannot change generation success/failure or evidence semantics.
- No network transmission or new runtime dependency.
- Full repository pytest is the final regression gate.

## Review Focus
- Telemetry store fills past 32 samples: ring must stay bounded and aggregates remain correct.
- Failed execution: reliability counter increments but failed latency does not define successful engine latency.
- Probe unsupported/throws: generation continues and sample uses UNKNOWN fields.
- Prompt containing sensitive content: no prompt/reference payload appears in sample serialization.
- Corrupt/malformed persisted record: reject/skip without producing an adaptive profile.

---

### Task 1: Device snapshot and telemetry records

**Files:**
- Create: `lola_aura_telemetry.py`
- Test: `tests/test_aura_telemetry.py`

- [ ] Write failing tests for immutable `RuntimeSnapshot` and `TelemetrySample`, storage probe, UNKNOWN RAM, and serialization excluding prompt/artifact bytes.
- [ ] Run `pytest tests/test_aura_telemetry.py -q`; verify RED.
- [ ] Implement stdlib-first `DeviceProbe`, schema-versioned records, and strict validation.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add AURA runtime telemetry records and device probe`.

### Task 2: Bounded telemetry store

**Files:**
- Modify: `lola_aura_telemetry.py`
- Modify: `tests/test_aura_telemetry.py`

- [ ] Write failing tests for 32-sample eviction, aggregate success/failure counters, mean/max successful elapsed time, and mean/max artifact size.
- [ ] Implement `TelemetryStore` with per `(engine_id, capability)` deque plus rolling aggregate.
- [ ] Ensure evicting recent samples does not decrement lifetime aggregate counters.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: keep bounded AURA telemetry aggregates`.

### Task 3: Evidence-based profile estimator

**Files:**
- Create: `lola_aura_profile_estimator.py`
- Test: `tests/test_aura_profile_estimator.py`

- [ ] Write failing test: fewer than 3 successes returns no profile.
- [ ] Write failing test: 3+ successes produce EngineProfile with conservative max observed successful latency.
- [ ] Verify RAM/storage/model footprint and quality are not fabricated from unrelated telemetry.
- [ ] Implement minimal estimator consuming TelemetryStore aggregates.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: derive AURA engine latency profile from evidence`.

### Task 4: Non-authoritative execution instrumentation

**Files:**
- Create: `lola_aura_instrumented_runtime.py`
- Test: `tests/test_aura_instrumented_runtime.py`

- [ ] Write failing success test around existing ProviderRuntime: elapsed time/artifact size recorded and evidence remains unchanged.
- [ ] Write failing failure test: failed provider records failure class and original exception/state semantics remain unchanged.
- [ ] Write failing telemetry-error test: store/probe exception cannot turn successful generation into failure.
- [ ] Implement wrapper using monotonic timing; do not modify ProviderRuntime authority logic unless tests prove unavoidable.
- [ ] Verify sample contains engine/provider ID only, never prompt/reference content.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: instrument AURA provider runtime without authority leakage`.

### Task 5: Regression and documentation gate

**Files:**
- Modify if needed: `docs/AURA_SEED.md`

- [ ] Run all AURA telemetry/profile/runtime tests.
- [ ] Run `pytest -q`; require zero failures.
- [ ] Document measured-vs-configured profile distinction and UNKNOWN behavior.
- [ ] Open PR against `main`.
- [ ] Inspect actual GitHub Actions jobs/logs.
- [ ] On failure follow `FAIL -> EVIDENCE -> ROOT CAUSE -> FIX -> RETRY -> VERIFY`; never weaken privacy/resource tests to obtain green.
- [ ] After merge, verify merge-commit CI before adding a concrete heavyweight model backend or LAN delegation.
