# MINIMA v1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add deterministic M0-M8 minimum-intervention routing to LOLA without weakening gateway authority, evidence, verification, novelty-before-external, AURA quality gates, or sovereign/offline behavior.

**Architecture:** `lola_minima.py` is a pure policy layer: it receives normalized route facts and selects the lowest eligible M0-M8 route; it performs no I/O, model calls, provider execution, or evidence promotion. Existing LOLA modules remain authoritative inside their domains. `lola_minima_metrics.py` records independent resource deltas only. Integration begins in shadow mode and is enabled only after parity/regression checks.

**Tech Stack:** Python 3.12, stdlib-only production code, pytest 8.4.2 tests, existing LOLA cognitive/AURA modules, GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-10-04-minima-v1-design.md`

## Global Constraints

- Kernel_AI remains cognitive authority; MINIMA is routing policy only.
- AURA remains bounded execution authority and retains capsule, quality, location, provider, validation, and telemetry gates.
- Escalate only when the cheaper permitted level cannot close the capability/evidence gap.
- No silent local-to-LAN/cloud/network fallback.
- External AI output never becomes verification by itself.
- Novelty must be frozen before external research where the existing research contract requires it.
- Deterministic inputs plus identical capability state must produce identical MINIMA decisions.
- Production MINIMA policy is stdlib-only and performs no external I/O/model calls.
- Resource metrics remain independent; no synthetic quality score.
- Green build alone is not completion: full-chain, stack, branch CI, and behavior checks must pass.

## Branch Strategy

Each level is isolated on a separate branch and built cumulatively so the final M8 branch contains M0-M8:

`minima/m0` from current `main` -> `minima/m1` from M0 -> ... -> `minima/m8` from M7 -> `minima/integration` from M8.

Do not merge partial M branches to `main` while building. Each branch gets its own RED test commit and GREEN implementation commit where practical. After M8, integration/checking occurs on `minima/integration`; only the verified integration PR targets `main`.

## Review Focus

- Missing/ambiguous authority must fail closed before MINIMA can authorize a route.
- Stale/unbound reuse candidates must never become M1.
- A failed local model/AURA route must not silently become M8/network.
- Cyclic or sequential dependency graphs must not be mislabeled as useful M7 parallelism.
- An optimization with lower resource use but worse correctness/evidence/security must be rejected.

---

### Task 1: M0 — direct/no-op contract and core MINIMA types

**Branch:** `minima/m0`

**Files:**
- Create: `lola_minima.py`
- Create: `tests/test_minima.py`

**Interfaces:**
- Produces `MinimaLevel`, `MinimaRequest`, `MinimaDecision`, `select_minimum_route(request: MinimaRequest) -> MinimaDecision`.
- M0 consumes only explicit normalized facts; it does not inspect repositories, caches, models, or providers itself.

- [ ] Write failing tests proving M0 is selected only for `already_satisfied=True` or explicitly deterministic direct completion and that malformed authority/provenance fails closed.
- [ ] Run `python -m pytest tests/test_minima.py -q`; expected RED because `lola_minima` does not exist.
- [ ] Implement immutable request/decision types, M0 reason codes, rejected-lower-level trace, and deterministic validation.
- [ ] Re-run `python -m pytest tests/test_minima.py -q`; expected GREEN.
- [ ] Commit RED then GREEN on `minima/m0`.

### Task 2: M1 — verified-result reuse

**Branch:** `minima/m1` based on `minima/m0`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`

**Interfaces:**
- Extend `MinimaRequest` with reusable-result metadata: bound provenance, validity/equivalence contract, evidence state, environment/version binding, invalidation/staleness state.
- M1 returns reuse identity in `route_id`; similarity alone is never sufficient.

- [ ] Add RED tests: valid bound reusable result -> M1; stale, contradicted, unbound, unknown-validity, or similarity-only candidate -> reject M1 and continue.
- [ ] Run focused tests and confirm RED for M1 assertions.
- [ ] Implement M1 eligibility as a pure predicate; reuse must be explicitly verified and valid.
- [ ] Re-run focused tests; expected GREEN.
- [ ] Commit RED then GREEN on `minima/m1`.

### Task 3: M2 — exact existing LOLA capability reuse

**Branch:** `minima/m2` based on `minima/m1`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Test compatibility: `tests/test_capability_envelope.py`

**Interfaces:**
- `MinimaRequest.available_capabilities` carries exact registered capability ids from the existing capability envelope/registry.
- M2 never invents a capability or grants execution authority.

- [ ] Add RED tests proving exact capability match selects M2, partial/semantic-name similarity does not, and M0/M1 still win when eligible.
- [ ] Run `python -m pytest tests/test_minima.py tests/test_capability_envelope.py -q`; confirm new RED only.
- [ ] Implement exact M2 registration match and route id.
- [ ] Re-run; expected GREEN with existing envelope tests unchanged.
- [ ] Commit RED then GREEN on `minima/m2`.

### Task 4: M3 — deterministic/native route

**Branch:** `minima/m3` based on `minima/m2`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Compatibility: `lola_fast_triage.py`, `tests/test_runtime_loop.py`

**Interfaces:**
- Request facts include `deterministic_solver_available` and the exact solver/capability id.
- M3 is policy only; actual deterministic inspection remains in existing modules.

- [ ] Add RED tests: deterministic/native solver beats Kernel_AI/model/AURA flags; absence of an exact solver prevents M3; M3 performs no I/O.
- [ ] Run MINIMA + runtime-loop tests; confirm RED only in new assertions.
- [ ] Implement M3 predicate and reason code.
- [ ] Re-run MINIMA + runtime-loop tests; expected GREEN.
- [ ] Commit RED then GREEN on `minima/m3`.

### Task 5: M4 — Kernel_AI fast reasoning

**Branch:** `minima/m4` based on `minima/m3`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Compatibility: `lola_cognition_ladder.py`, `tests/test_new_lola_methods.py`

**Interfaces:**
- M4 authorizes the existing zero/low-cost Kernel_AI cognitive path; it does not replace `smallest_capability`.
- Request carries an explicit unresolved reasoning gap after M0-M3 rejection.

- [ ] Add RED tests proving M4 requires an unresolved reasoning gap and lower routes rejected; deterministic/reuse routes always beat M4.
- [ ] Run MINIMA + cognition-ladder tests and confirm RED for new behavior.
- [ ] Implement M4 selection and preserve existing cognition ladder as downstream authority.
- [ ] Re-run; expected GREEN and all existing ladder invariants unchanged.
- [ ] Commit RED then GREEN on `minima/m4`.

### Task 6: M5 — local small-model route with no network fallback

**Branch:** `minima/m5` based on `minima/m4`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Compatibility: `lola_model_tiers.py`, `lola_capability_envelope.py`, `tests/test_model_tiers.py`, `tests/test_capability_envelope.py`, `tests/test_sovereign_runtime.py`

**Interfaces:**
- M5 consumes declared local tier availability; registration is visibility.
- A missing/failed local tier returns unresolved/fail-closed; it never implies M8 authorization.

- [ ] Add RED tests: registered local small tier -> M5 only after M0-M4 fail; unregistered/budget-exhausted local tier cannot be selected; network availability alone cannot convert local failure into external selection.
- [ ] Run focused MINIMA/model/envelope/sovereign tests; confirm RED for new assertions.
- [ ] Implement M5 eligibility using declared facts compatible with `TierRegistry` semantics.
- [ ] Re-run; expected GREEN and sovereign blackout behavior preserved.
- [ ] Commit RED then GREEN on `minima/m5`.

### Task 7: M6 — bounded specialist/AURA route

**Branch:** `minima/m6` based on `minima/m5`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Compatibility: `lola_aura_seed.py`, `lola_aura_engine_profile.py`, `lola_aura_provider_runtime.py`, `tests/test_aura_seed.py`, `tests/test_aura_engine_profile.py`, `tests/test_aura_provider_runtime.py`

**Interfaces:**
- M6 consumes only specialist eligibility facts: exact modality/capability required, provider/engine eligible, authority/capsule permits location/network, quality floor satisfiable.
- Provider availability alone is insufficient.

- [ ] Add RED tests: image/media capability with eligible bounded specialist -> M6; text-only deterministic task cannot invoke AURA; quality/location/authority failure blocks M6; failed local specialist does not imply remote fallback.
- [ ] Run focused MINIMA/AURA tests; confirm RED for new assertions.
- [ ] Implement M6 policy predicate without calling AURA.
- [ ] Re-run; expected GREEN and AURA's own provider/validation gates remain authoritative.
- [ ] Commit RED then GREEN on `minima/m6`.

### Task 8: M7 — bounded parallel agents

**Branch:** `minima/m7` based on `minima/m6`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Compatibility: `lola_parallelism_planner.py`, `lola_agent_roles.py`, `tests/test_cognitive_mesh.py`, `tests/test_agent_roles_observe.py`

**Interfaces:**
- Request carries dependency-plan facts derived from `plan_parallelism`: independent work count, cycle-free status, and whether parallelism is actually useful.
- MINIMA does not construct hidden agent graphs itself.

- [ ] Add RED tests: two or more genuinely independent unresolved work items can select M7; sequential graph does not; cycle fails closed; one task never spawns a pool; lower M0-M6 routes still win.
- [ ] Run focused tests and confirm RED for M7 assertions.
- [ ] Implement M7 predicate and bounded agent-count intent.
- [ ] Re-run; expected GREEN including existing cycle/role tests.
- [ ] Commit RED then GREEN on `minima/m7`.

### Task 9: M8 — external research/remote model final tier

**Branch:** `minima/m8` based on `minima/m7`

**Files:**
- Modify: `lola_minima.py`
- Modify: `tests/test_minima.py`
- Compatibility: `lola_research_stages.py`, `lola_runtime_loop.py`, `tests/test_runtime_loop.py`, `tests/test_interaction_gateway.py`, `tests/test_model_tiers.py`

**Interfaces:**
- M8 requires explicit external authority/network eligibility plus all lower permitted routes rejected.
- For research, novelty/frozen-hypothesis eligibility remains mandatory; external AI remains inferred evidence only.

- [ ] Add RED tests: M8 is final tier; no network/authority -> fail closed; unfrozen research -> reject/quarantine; local failure alone never authorizes M8; identical state is deterministic.
- [ ] Run focused MINIMA/research/gateway/model tests and confirm RED for M8 assertions.
- [ ] Implement M8 predicate and explicit denial reason codes.
- [ ] Re-run; expected GREEN with novelty-before-external and gateway laws unchanged.
- [ ] Commit RED then GREEN on `minima/m8`.

### Task 10: Metrics, shadow integration, safe `/flow`, and final verification

**Branch:** `minima/integration` based on `minima/m8`

**Files:**
- Create: `lola_minima_metrics.py`
- Create: `tests/test_minima_metrics.py`
- Modify: `lola_cognitive_loop.py`
- Modify: `lola_cognitive_entry.py`
- Modify: `lola_presentation.py`
- Modify: `lola_stack_verify.py`
- Modify: `lola_full_chain_smoke.py`
- Modify: `tests/test_cognitive_entry.py`
- Modify: `tests/test_delta_observe_stack.py`
- Modify: `tests/test_full_chain_smoke.py`
- Modify: `.github/workflows/toolchain-check.yml`

**Interfaces:**
- `MinimaMetrics` stores independent counters and baseline identity.
- `compare_minima_run(baseline: MinimaMetrics, candidate: MinimaMetrics) -> dict` reports per-axis deltas and never a quality score.
- Cognitive entry/loop initially expose `minima_shadow` decision only; current execution path remains unchanged until parity evidence exists.
- `/flow` receives safe routing facts: selected M-level, reason code, rejected lower levels, higher levels skipped; never hidden reasoning.

- [ ] Write RED tests for metrics independence, shadow-mode non-interference, safe trace, MINIMA module stack import, full-chain determinism, and optimization rejection when evidence/correctness/security is worse.
- [ ] Run `python -m pytest tests/test_minima.py tests/test_minima_metrics.py tests/test_cognitive_entry.py tests/test_full_chain_smoke.py tests/test_delta_observe_stack.py -q`; confirm RED.
- [ ] Implement metrics and shadow integration with no behavior switch.
- [ ] Update stack verifier/module list and CI compile coverage for `lola_minima.py` and `lola_minima_metrics.py`.
- [ ] Run focused tests; expected GREEN.
- [ ] Run full suite: `python -m pytest tests -q`; expected GREEN.
- [ ] Run sovereign smoke: `python lola.py --cognitive-smoke`; expected `passed=true`, `external_used=false`.
- [ ] Run full chain: `python lola.py --full-chain-smoke`; expected all checks green plus MINIMA shadow does not alter existing result.
- [ ] Run stack verify: `python lola.py --stack-verify`; expected `passed=true` and MINIMA modules import.
- [ ] Verify branch CI on the exact `minima/integration` head. Treat pending/skipped/no-run as UNKNOWN, not PASS.
- [ ] Compare `main...minima/integration` and confirm scope contains only MINIMA, tests, integration seams, CI, and documentation.
- [ ] Open one integration PR to `main`; do not merge until exact-head CI is green and review finds no authority/evidence regression.

## Completion Gate

M0-M8 is complete only when all nine cumulative branches exist, each level's tests demonstrate its ordering/fail-closed contract, `minima/integration` contains the full stack, complete pytest/full-chain/stack/sovereign checks are green on the exact head, and shadow-mode evidence shows that MINIMA does not reduce correctness/evidence/security. Resource reductions are reported as measured deltas only; no performance gain is claimed without measurements.
