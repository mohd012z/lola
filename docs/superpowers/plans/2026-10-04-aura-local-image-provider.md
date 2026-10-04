# AURA Local Image Provider Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a safe engine-neutral local text-to-image provider that executes a configured local process, returns real image bytes through the existing AURA ProviderRuntime, and reaches cognitive verification only after independent image validation.

**Architecture:** `LocalImageProvider` implements the existing provider contract and owns only bounded local-process invocation plus artifact retrieval. A new image validator independently verifies PNG/JPEG/WebP signatures before evidence is accepted. Provider registration is health-gated; no mock fallback is permitted for a requested real provider.

**Tech Stack:** Python stdlib (`subprocess`, `tempfile`, `pathlib`, `shutil`, `os`), existing AURA provider/runtime/validation modules, unittest/pytest.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-local-image-provider.md`

## Global Constraints
- `media.image.generate` only.
- No shell invocation and no network dependency.
- No automatic model download.
- Local engine is execution-only and cannot self-verify.
- Output must remain inside an isolated per-job workspace and cannot be a symlink.
- Timeout and artifact-size limits are mandatory.
- Mock provider remains test infrastructure, never silent production fallback.
- Full repository pytest is the final regression gate.

## Review Focus
- Prompt contains shell metacharacters/quotes/newlines: they must remain one bounded argument, never executable syntax.
- Engine writes through a symlink or `../` escape: reject before reading bytes.
- Engine emits a `.png` containing non-PNG bytes: independent image validation must reject it.
- Engine hangs or floods stdout/stderr: timeout and bounded diagnostics must prevent resource runaway.
- Real provider is unavailable: AURA must block/fail rather than substitute deterministic mock output.

---

### Task 1: Local process provider

**Files:**
- Create: `lola_aura_local_image.py`
- Test: `tests/test_aura_local_image.py`

**Interfaces:**
- Consumes: `ProviderRequest`, `ProviderResult`, existing ProviderAdapter shape.
- Produces: `LocalImageConfig`, `LocalImageProvider.execute(request) -> ProviderResult`, `LocalImageProvider.health() -> bool`.

- [ ] Write failing tests using a temporary Python fixture command that writes a tiny real PNG; include prompt metacharacter preservation.
- [ ] Run `pytest tests/test_aura_local_image.py -q` and verify RED.
- [ ] Implement immutable config, argv-template expansion, isolated temp workspace, `subprocess.run(..., shell=False, timeout=...)`, bounded output file read, and ProviderResult.
- [ ] Add failing tests for timeout, non-zero exit, missing output, oversized output, symlink output, and path escape.
- [ ] Implement fail-closed checks without broadening scope.
- [ ] Run local-provider tests and require GREEN.
- [ ] Commit `feat: add engine-neutral AURA local image provider`.

### Task 2: Independent image signature validation

**Files:**
- Modify: `lola_aura_validation.py`
- Test: `tests/test_aura_image_validation.py`

**Interfaces:**
- Consumes: `ProviderResult`.
- Produces: `ImageArtifactValidator.validate(result) -> ArtifactEvidence`.

- [ ] Write failing tests for valid PNG/JPEG/WebP signatures and forged extension/media type.
- [ ] Run targeted tests and verify RED.
- [ ] Implement signature detection with stdlib byte checks; do not trust filename alone.
- [ ] Require generic payload-size/media checks before image-specific acceptance.
- [ ] Run validator tests and require GREEN.
- [ ] Commit `feat: validate AURA image artifacts independently`.

### Task 3: Health-gated local registration

**Files:**
- Create: `lola_aura_local_registry.py`
- Test: `tests/test_aura_local_registry.py`

**Interfaces:**
- Consumes: `AuraSeed`, `CapabilityProvider`, `LocalImageProvider`.
- Produces: `register_local_image_provider(aura, provider, quality=..., cost=...) -> bool`.

- [ ] Write failing tests: resolvable healthy provider registers; missing executable does not register; no mock substitution occurs.
- [ ] Run targeted tests and verify RED.
- [ ] Implement minimal health-gated registration for LOCAL `media.image.generate`.
- [ ] Run registry tests and require GREEN.
- [ ] Commit `feat: health-gate AURA local image capability`.

### Task 4: End-to-end real artifact proof

**Files:**
- Create: `tests/test_aura_local_image_runtime.py`
- Modify only if required: `docs/AURA_SEED.md`

**Interfaces:**
- Consumes: `AuraSeed`, `AuraEpisodeBridge`, `ProviderRuntime`, `LocalImageProvider`, `ImageArtifactValidator`, `build_episode`.
- Produces: proof of real local artifact -> independent evidence -> VERIFIED episode.

- [ ] Write end-to-end test with a fixture subprocess generating a tiny PNG into the per-job output path.
- [ ] Verify exact state path `QUEUED -> RUNNING -> VALIDATING -> COMPLETED` through episode events.
- [ ] Verify evidence ID is SHA-256-derived from actual generated bytes.
- [ ] Add forged-image counterpart and require FAILED episode with no positive evidence.
- [ ] Run all AURA tests.
- [ ] Run `pytest -q` and require zero failures.
- [ ] Update AURA documentation with local-provider boundary and deferred real model configuration.
- [ ] Commit `test: prove local AURA image execution end to end`.

### Task 5: PR and merge gate

- [ ] Open PR against `main`.
- [ ] Inspect the actual GitHub Actions job/logs, not only PR status.
- [ ] Require targeted tests plus full pytest GREEN before merge recommendation.
- [ ] On failure use `FAIL -> EVIDENCE -> ROOT CAUSE -> FIX -> RETRY -> VERIFY`; never weaken security tests to obtain green.
- [ ] After merge, verify merge-commit CI before adding image editing or a concrete model-engine configuration.
