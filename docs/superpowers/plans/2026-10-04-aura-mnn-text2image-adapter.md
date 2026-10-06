# AURA MNN Text-to-Image Adapter Implementation Plan

**Goal:** Add LOLA's first concrete text-to-image execution boundary through a benchmark-only MNN adapter, while preserving probe, validation, evidence, telemetry, qualification, and production-selector authority.

**Architecture:** A normalized `MNNGenerationRequest` is executed by a bridge abstraction. The adapter controls the output path and treats bridge success as untrusted until the existing image validator accepts the artifact. CI uses a fake bridge for contract proof; real MNN/device inference remains a separate benchmark gate.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-mnn-text2image-adapter.md`

## File structure
- Create `lola_aura_mnn_adapter.py` — request/result contracts, adapter, output containment, benchmark gate.
- Create `lola_aura_mnn_bridge.py` — bridge protocol and safe subprocess bridge.
- Create `tests/test_aura_mnn_adapter.py` — request bounds, gate, output and validation behavior.
- Create `tests/test_aura_mnn_bridge.py` — argv/shell/timeout/error contract.
- Create `tests/test_aura_mnn_text2image_flow.py` — fake-bridge integration through validation/evidence/telemetry boundaries.
- Modify existing provider/runtime wiring only after focused contracts are green.

## Global constraints
- UNKNOWN MNN is benchmark-only; production remains QUALIFIED-only.
- No network/model download behavior.
- Prompt never enters a shell command string.
- Output is adapter-controlled and path-contained.
- Native exit success is not artifact success.
- Existing validator is mandatory before evidence.
- Fake bridge results are never described as real MNN inference.
- Real Android/JNI integration is deferred behind the bridge interface.

### Task 1 — Request and bridge contracts
- [ ] Write failing tests for immutable request, bounded prompt/dimensions/steps/seed and output format.
- [ ] Write failing tests for bridge result and fake bridge contract.
- [ ] Implement minimal contracts in `lola_aura_mnn_adapter.py` and `lola_aura_mnn_bridge.py`.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add MNN text-to-image execution contracts`.

### Task 2 — Safe subprocess bridge
- [ ] Write failing test proving argv execution with `shell=False` and prompt not interpolated as shell syntax.
- [ ] Write timeout/non-zero/missing executable tests.
- [ ] Bound stdout/stderr diagnostics.
- [ ] Implement `SubprocessMNNBridge` with explicit timeout and deterministic error result.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add bounded MNN subprocess bridge`.

### Task 3 — Benchmark admission and output containment
- [ ] Write failing test: PROBE_BLOCKED cannot execute.
- [ ] Write failing test: READY_FOR_BENCHMARK + UNKNOWN may execute only when caller explicitly supplies BENCHMARK admission.
- [ ] Write failing test: production/implicit mode rejects UNKNOWN.
- [ ] Write foreign output path/traversal/missing output tests.
- [ ] Implement adapter-controlled unique temporary output and containment checks.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: gate MNN generation behind benchmark admission`.

### Task 4 — Validator and evidence integration
- [ ] Inspect current `ImageArtifactValidator` and provider evidence interfaces before modifying wiring.
- [ ] Write failing tests: process success + malformed image fails; valid fixture image passes validator.
- [ ] Reuse existing validator/evidence code; do not duplicate image validation.
- [ ] Ensure bridge result cannot directly create validated evidence.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: validate MNN outputs before artifact evidence`.

### Task 5 — Telemetry and qualification boundary
- [ ] Write integration test using deterministic fake bridge: successful validated generation records execution telemetry.
- [ ] Write failure test: bridge/validator failure records failure without promoting qualification.
- [ ] Prove one success leaves qualification UNKNOWN under current minimum-success policy.
- [ ] Prove repeated measured success may be consumed by existing qualification layer; do not add a second qualification implementation.
- [ ] Run telemetry/qualification/adapter tests; require GREEN.
- [ ] Commit `test: prove MNN benchmark evidence pipeline`.

### Task 6 — Provider/runtime wiring
- [ ] Inspect existing AURA provider registration and `ProviderRuntime` contracts.
- [ ] Add the smallest MNN provider adapter necessary to expose `media.image.generate` in explicit benchmark mode.
- [ ] Do not register fake bridge in production provider registry.
- [ ] Do not enable MNN production routing until qualification returns QUALIFIED.
- [ ] Run provider/runtime/adaptive-selector tests; require GREEN.
- [ ] Commit `feat: wire benchmark-only MNN provider into AURA`.

### Task 7 — Regression and real-device handoff
- [ ] Run MNN adapter/bridge/flow tests.
- [ ] Run probe, adaptive selector, qualification, profile, telemetry, local-provider and validator suites.
- [ ] Run full `pytest -q`; require zero failures.
- [ ] Open PR and inspect actual GitHub Actions results before merge recommendation.
- [ ] Document CI result as contract verification only, not real MNN generation.
- [ ] After merge-commit CI is green, prepare a separate real-device benchmark procedure for MNN runtime + compatible model on Android/desktop.
- [ ] Do not claim text-to-image capability is operational until a real MNN benchmark produces an artifact that passes LOLA validation and evidence generation.

## Falsification targets
- A prompt containing shell metacharacters must remain plain prompt data.
- Exit code 0 with no image must fail.
- Exit code 0 with malformed image must fail.
- Bridge returning a path outside controlled output must fail.
- Successful probe must not imply QUALIFIED.
- One valid image must not imply production readiness.
- CI fake-bridge success must not be reported as MNN model success.
