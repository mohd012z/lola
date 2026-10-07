# AURA Adaptive Engine Selector Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Select the best eligible image engine from measured qualification/profile evidence while keeping UNKNOWN/REJECTED engines out of automatic production routing and preventing engine thrashing.

**Architecture:** A pure selector consumes candidate qualification summaries, EngineProfile values, DeviceBudget, mode, quality floor, and optional current engine. Hard gates run before deterministic ranking. A small hysteresis policy protects an eligible current engine from marginal latency-based switching without affecting validation or execution authority.

**Tech Stack:** Python stdlib, existing `lola_aura_engine_qualification.py`, `lola_aura_engine_profile.py`, pytest.

**Spec:** `docs/superpowers/specs/2026-10-04-aura-adaptive-selector.md`

## Global Constraints
- PRODUCTION automatically permits QUALIFIED engines only.
- BENCHMARK may explicitly permit UNKNOWN engines; REJECTED remains excluded.
- No implicit production-to-benchmark fallback.
- Capability, qualification, profile presence, DeviceBudget, and quality floor are hard gates before ranking.
- Default hysteresis threshold: challenger must be at least 15% faster on conservative measured generation latency when the current engine remains eligible.
- Selector never sees prompt text, generated image bytes, credentials, references, or environment values.
- Selector cannot execute providers, validate artifacts, or mark CognitiveEpisodes verified.
- Full repository pytest is the final regression gate.

## Review Focus
- UNKNOWN engine with excellent latency in PRODUCTION must still be excluded.
- Current engine becomes REJECTED/unavailable: hysteresis must not retain it.
- Challenger is only 5% faster: current eligible engine should remain selected.
- Missing profile or quality below floor must exclude candidate before ranking.
- Equal candidates must resolve deterministically by stable engine ID.

---

### Task 1: Candidate and selector contracts

**Files:**
- Create: `lola_aura_adaptive_selector.py`
- Test: `tests/test_aura_adaptive_selector.py`

**Interfaces:**
- `SelectionMode` enum: `PRODUCTION`, `BENCHMARK`
- immutable `EngineCandidate(engine_id, qualification, profile, available=True)`
- immutable `SelectionPolicy(hysteresis_fraction=0.15)`
- `select_adaptive_engine(...) -> EngineCandidate`

- [ ] Write failing tests proving PRODUCTION excludes UNKNOWN and REJECTED engines.
- [ ] Write failing test proving BENCHMARK may select UNKNOWN when explicitly requested.
- [ ] Run `pytest tests/test_aura_adaptive_selector.py -q`; verify RED.
- [ ] Implement contracts and qualification-mode gates only.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: add AURA adaptive selector contracts`.

### Task 2: Device/profile/quality hard gates

**Files:**
- Modify: `lola_aura_adaptive_selector.py`
- Modify: `tests/test_aura_adaptive_selector.py`

- [ ] Write failing tests for unavailable candidate, capability mismatch, missing profile, DeviceBudget mismatch, and quality-floor mismatch.
- [ ] Reuse existing `profile_fits`; do not duplicate resource policy.
- [ ] Implement hard-gate filtering before any ranking.
- [ ] Verify no candidate raises a clear `LookupError` rather than silently selecting mock/UNKNOWN.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: enforce AURA selector hard gates`.

### Task 3: Deterministic evidence-based ranking

**Files:**
- Modify: `lola_aura_adaptive_selector.py`
- Modify: `tests/test_aura_adaptive_selector.py`

- [ ] Write failing tests for priority, measured reliability, quality, conservative generation latency, resource demand, and stable engine-id tie break.
- [ ] Implement one deterministic rank key; qualification state remains a gate, not a rank bonus.
- [ ] Verify hard constraints dominate preferences.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: rank qualified AURA engines deterministically`.

### Task 4: Hysteresis and failover

**Files:**
- Modify: `lola_aura_adaptive_selector.py`
- Modify: `tests/test_aura_adaptive_selector.py`

- [ ] Write failing test: challenger <15% faster retains eligible current engine when other gates/rank dimensions are equivalent.
- [ ] Write failing test: challenger >=15% faster may replace current engine.
- [ ] Write failing tests: REJECTED/unavailable/out-of-budget current engine receives no hysteresis protection.
- [ ] Implement hysteresis after eligibility/ranking, never before hard gates.
- [ ] Run targeted tests; require GREEN.
- [ ] Commit `feat: prevent AURA engine selection thrashing`.

### Task 5: Integration proof and regression gate

**Files:**
- Create: `tests/test_aura_adaptive_selection_flow.py`
- Modify documentation only if needed: `docs/AURA_SEED.md`

- [ ] Build measured TelemetryStore samples for two candidate engines.
- [ ] Qualify both via existing qualification layer.
- [ ] Derive profiles via existing profile estimator.
- [ ] Feed candidates to adaptive selector and verify expected engine selection under DeviceBudget.
- [ ] Add negative proof: UNKNOWN/REJECTED candidate cannot become production default even when faster.
- [ ] Run all AURA selector/qualification/profile/telemetry tests.
- [ ] Run `pytest -q`; require zero failures.
- [ ] Open PR against `main` and inspect actual GitHub Actions jobs/logs before merge recommendation.
- [ ] On failure use `FAIL -> EVIDENCE -> ROOT CAUSE -> FIX -> RETRY -> VERIFY`; never weaken eligibility or hysteresis tests to obtain green.
