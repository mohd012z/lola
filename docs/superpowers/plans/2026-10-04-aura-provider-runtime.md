# AURA Provider Runtime Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a provider-neutral executable runtime behind AURA-SEED, proven end-to-end with a deterministic mock provider and independent artifact validation.

**Architecture:** Kernel_AI continues to create immutable execution intent; AURA-SEED selects the bounded provider; a new ProviderRuntime invokes a provider adapter, then hands untrusted output to an independent validator before the existing AuraEpisodeBridge can emit positive verification evidence. Provider code cannot mark itself verified or complete the job directly.

**Tech Stack:** Python stdlib, dataclasses/protocols, hashlib, unittest/pytest, existing `lola_aura_seed.py`, `lola_aura_episode_bridge.py`, `lola_cognitive_episode.py`.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-provider-runtime.md`

## Global Constraints
- No new runtime dependency in this slice.
- No network access.
- Provider output is untrusted until independent validation passes.
- Required AURA state path is `QUEUED -> RUNNING -> VALIDATING -> COMPLETED`.
- Failure produces no positive verification evidence.
- Full repository pytest is the final regression gate.

## Review Focus
- Provider returns a result claiming a different provider/capability: runtime must fail closed.
- Provider returns empty or oversized bytes: validator must reject before completion.
- Provider raises after RUNNING: job must become FAILED and episode must not verify.
- Runtime is asked to execute an already terminal job: reject without duplicate provider work.
- Identical canonical mock requests: artifact SHA-256 must be stable.

---

### Task 1: Provider contracts and deterministic mock

**Files:**
- Create: `lola_aura_provider.py`
- Test: `tests/test_aura_provider.py`

**Interfaces:**
- Consumes: `ExecutionCapsule`, `JobTicket` from `lola_aura_seed`.
- Produces: `ProviderRequest`, `ProviderResult`, `ProviderAdapter`, `DeterministicMockProvider`.

- [ ] **Step 1: Write failing tests** for deterministic output, immutable request fields, and capability declaration.
- [ ] **Step 2: Run** `pytest tests/test_aura_provider.py -q`; verify RED for missing module/interfaces.
- [ ] **Step 3: Implement minimal contracts and deterministic mock** using canonical JSON + SHA-256-derived payload.
- [ ] **Step 4: Run** `pytest tests/test_aura_provider.py -q`; verify GREEN.
- [ ] **Step 5: Commit** `feat: add AURA provider contracts and deterministic mock`.

### Task 2: Independent artifact validator

**Files:**
- Create: `lola_aura_validation.py`
- Test: `tests/test_aura_validation.py`

**Interfaces:**
- Consumes: `ProviderResult`.
- Produces: `ArtifactEvidence`, `ArtifactValidator.validate(result) -> ArtifactEvidence`.

- [ ] **Step 1: Write failing tests** for valid payload hash, empty payload, oversize payload, and required media type.
- [ ] **Step 2: Run** `pytest tests/test_aura_validation.py -q`; verify RED.
- [ ] **Step 3: Implement minimal deterministic validator**, default maximum payload 8 MiB for the mock-runtime test boundary.
- [ ] **Step 4: Run** validator tests; verify GREEN.
- [ ] **Step 5: Commit** `feat: add independent AURA artifact validation`.

### Task 3: Provider runtime state machine integration

**Files:**
- Create: `lola_aura_provider_runtime.py`
- Test: `tests/test_aura_provider_runtime.py`

**Interfaces:**
- Consumes: `AuraSeed`, `AuraEpisodeBridge`, `ProviderAdapter`, `ArtifactValidator`, existing `JobState`.
- Produces: `ProviderRuntime.execute(job_id) -> ArtifactEvidence`.

- [ ] **Step 1: Write failing happy-path test** proving state path RUNNING -> VALIDATING -> COMPLETED and evidence propagation.
- [ ] **Step 2: Run targeted test** and verify RED.
- [ ] **Step 3: Implement minimal runtime happy path**.
- [ ] **Step 4: Add failing contract-mismatch and provider-exception tests**.
- [ ] **Step 5: Implement fail-closed normalization** to FAILED with no positive evidence.
- [ ] **Step 6: Add failing terminal-job re-execution test**, then reject terminal execution before provider invocation.
- [ ] **Step 7: Run** `pytest tests/test_aura_provider_runtime.py -q`; verify GREEN.
- [ ] **Step 8: Commit** `feat: execute AURA providers behind validation gate`.

### Task 4: Cognitive episode end-to-end proof

**Files:**
- Modify: `tests/test_aura_provider_runtime.py`
- Optional documentation update: `docs/AURA_SEED.md`

**Interfaces:**
- Consumes: existing `build_episode(events, trace_id)`.
- Produces: regression proof that provider execution becomes VERIFIED only through validator evidence.

- [ ] **Step 1: Add failing end-to-end test**: submit job -> runtime execute -> `build_episode()` -> outcome `VERIFIED`, evidence ID equals validator artifact ID.
- [ ] **Step 2: Add failure counterpart**: invalid provider payload -> outcome `FAILED`, no supporting evidence IDs.
- [ ] **Step 3: Implement only any glue required by these tests**; do not broaden scope.
- [ ] **Step 4: Run targeted AURA tests**: `pytest tests/test_aura_seed.py tests/test_aura_episode_bridge.py tests/test_aura_provider.py tests/test_aura_validation.py tests/test_aura_provider_runtime.py -q`.
- [ ] **Step 5: Run full regression**: `pytest -q` and require zero failures.
- [ ] **Step 6: Update AURA documentation** with provider runtime boundary and explicitly deferred real-engine adapters.
- [ ] **Step 7: Commit** `test: prove AURA provider runtime end to end`.

### Task 5: PR verification gate

**Files:** none beyond prior tasks.

- [ ] **Step 1: Push/open PR** against `main`.
- [ ] **Step 2: Inspect GitHub Actions job**, not only commit status.
- [ ] **Step 3: Require targeted tests and full pytest to be green** before merge recommendation.
- [ ] **Step 4: If CI fails, use FAIL -> EVIDENCE -> ROOT CAUSE -> FIX -> RETRY -> VERIFY; do not weaken tests to obtain green.**
- [ ] **Step 5: After merge, recheck the merge commit workflow before starting a real image adapter.**
