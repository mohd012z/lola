# MINIMA v1 — Minimum Intervention Architecture

## Intent

MINIMA is a deterministic complexity-control layer for LOLA. Its purpose is to preserve LOLA's evidence, security, novelty, offline-sovereignty, and verification guarantees while avoiding unnecessary models, agents, tools, external research, memory writes, and specialist engines.

The governing rule is:

> Escalate only when the cheaper permitted level cannot close the capability or evidence gap.

MINIMA is not a new cognitive authority. Kernel_AI remains responsible for cognition and AURA remains a bounded specialist/execution path. MINIMA only selects the least expensive eligible route before expensive cognition or execution is invoked.

## Success criteria

A MINIMA-routed workload is an improvement only when:

1. correctness is not lower than the baseline route;
2. evidence state is not lower than the baseline route;
3. security/authority constraints are unchanged or stricter;
4. sovereign/offline execution remains reachable;
5. at least one measured resource dimension improves when a cheaper route is selected;
6. no hidden local-to-LAN/cloud fallback occurs.

Resource dimensions are measured independently: model calls, external calls, agents spawned, tool invocations, wall time, memory, disk writes, and work performed. No aggregate quality percentage is introduced.

## Placement

The target chain becomes:

```text
HUMAN
  -> Interaction Gateway
  -> KIPEnvelope / authority + provenance
  -> MINIMA
       -> M0 NOOP/direct deterministic response
       -> M1 reuse verified result
       -> M2 reuse existing LOLA capability
       -> M3 stdlib/native/deterministic rule
       -> M4 Kernel_AI fast reasoning
       -> M5 local small-model route
       -> M6 bounded specialist engine / AURA
       -> M7 bounded parallel agents
       -> M8 external research/model
  -> existing cognitive/evidence path selected by MINIMA
  -> Evidence Bus
  -> Observe / Recheck
  -> Epistemic Fuse
  -> Learning Governor
```

MINIMA executes after the gateway has established provenance and authority. It cannot bypass the gateway, Evidence Bus, Epistemic Fuse, Observe/Recheck, or Learning Governor.

## Escalation contract

Each level returns a structured decision containing the selected level, reason, unresolved gap, eligibility evidence, and resource intent. A level may be selected only when all lower eligible levels were either sufficient and selected or explicitly rejected with a machine-readable reason.

### M0 — NOOP / direct
Use when no execution is necessary, the request is already satisfied by trusted deterministic state, or a deterministic response can be produced without invoking a capability engine.

### M1 — verified reuse
Reuse only artifacts/results whose provenance remains bound and whose validity conditions still hold. Stale, contradicted, unbound, or merely claimed results are ineligible.

### M2 — existing capability
Prefer an already-registered LOLA capability that exactly covers the required scope. Do not create a new abstraction when an existing capability closes the gap.

### M3 — native/deterministic
Prefer Python stdlib, platform-native mechanisms, deterministic rules, or already-installed primitives when they can meet the evidence requirement.

### M4 — Kernel_AI fast reasoning
Use the cheapest Kernel_AI cognitive path that can close the reasoning gap. Existing cognition-ladder constraints remain authoritative.

### M5 — local small model
Use only when deterministic/fast reasoning is insufficient and a permitted local model is available. Absence or failure does not authorize network escalation.

### M6 — specialist/AURA
Use a specialist engine only for capability gaps requiring that modality or execution domain. AURA is not invoked merely because it is available.

### M7 — bounded agents
Parallelism requires an explicit dependency graph and demonstrable independent work. Agent count is minimized; the verifier role remains mandatory where the existing agent-role contract requires it.

### M8 — external
External research or remote models remain the final escalation tier and continue to obey staged-research, source hierarchy, authority, privacy, and evidence rules. External AI output is not verification.

## Fail-closed rules

MINIMA must fail closed when:

- authority/provenance is incomplete;
- route eligibility cannot be established;
- a cached result is stale or unbound;
- the dependency graph contains a cycle;
- an offline/local route fails and only an unapproved network route remains;
- an optimization would lower the evidence state or bypass verification;
- a specialist engine reports success without observation-grade evidence.

Failure returns an explicit unresolved-gap result to the existing escalation/recheck machinery; it does not invent success.

## Core interfaces

`lola_minima.py` owns policy and deterministic route selection. It must not perform external I/O or model calls itself.

Proposed data contracts:

- `MinimaLevel`: M0 through M8.
- `MinimaRequest`: normalized task requirements, authority, required capability, evidence target, offline/network constraints, available capabilities, and reusable-result metadata.
- `MinimaDecision`: selected level, route id, reason code, unresolved gaps, rejected lower levels, and expected resource class.
- `select_minimum_route(request: MinimaRequest) -> MinimaDecision`.

`lola_minima_metrics.py` owns measurement only. Metrics never decide whether a claim is true and never replace Evidence Bus state.

- `MinimaMetrics`: model calls, external calls, agents, tools, elapsed time, memory/disk counters when measurable, selected level, and baseline identity.
- `compare_minima_run(baseline, candidate)` reports per-dimension deltas without collapsing them into a single score.

## Integration boundaries

MINIMA reuses rather than duplicates:

- `lola_interaction_gateway` for authority/provenance;
- `lola_fast_triage` and `lola_cognition_ladder` for cognitive escalation inside Kernel_AI;
- `lola_parallelism_planner` for dependency-safe agent work;
- `lola_research_stages` for external research;
- `lola_evidence_bus` for evidence;
- `lola_observe` / `lola_recheck` for behavioral verification;
- `lola_epistemic_fuse` for verification gating;
- `lola_runtime_loop.learning_governor` for promotion/rejection.

No existing evidence or security invariant is weakened.

## Cache/reuse safety

Reuse is allowed only when a result has bound provenance plus explicit validity metadata. Cache lookup must distinguish semantic similarity from verified equivalence. Similarity alone can nominate a candidate but cannot authorize reuse.

A reusable item must identify its producer, input/fingerprint or equivalence contract, evidence state, relevant environment/version binding, and invalidation condition. Unknown validity means no reuse.

## Complexity control

MINIMA treats complexity as a cost justified by unresolved uncertainty/capability gaps, not by the number of engines LOLA possesses. Availability never implies invocation.

The following are anti-patterns and must be testable:

- spawning multiple agents for sequential work;
- invoking AURA for text-only deterministic work;
- invoking an LLM for a stdlib-solvable transformation;
- external research before internally required novelty freeze;
- creating a new capability wrapper when an exact registered capability exists;
- network fallback after local failure without explicit authority.

## Observability

Every decision exposes a safe route trace suitable for `/flow`:

```text
MINIMA M3
selected: deterministic/native
reason: closes capability + evidence gap
rejected: M0 no existing answer; M1 no valid reusable result; M2 no exact capability
higher levels skipped: M4-M8 unnecessary
```

The trace must not expose hidden reasoning. It records routing facts and reason codes only.

## Testing strategy

Development is TDD. Required behavioral classes:

1. M0 direct/no-op path performs no model/tool/external invocation.
2. Valid M1 reuse succeeds; stale/unbound reuse is rejected.
3. M2 exact-capability reuse wins over new abstraction/model use.
4. M3 deterministic solution wins over Kernel_AI/model escalation.
5. M4-M6 escalate only when lower routes expose a concrete gap.
6. M7 refuses unnecessary/cyclic parallelism.
7. M8 cannot run without external authority and staged-research eligibility.
8. Local-model failure never silently falls to network.
9. Lower resource cost with lower evidence/correctness is rejected as an optimization.
10. Repeated identical inputs with identical capability state produce the same decision.
11. Existing full-chain and stack verification remain green.
12. Benchmark comparison reports independent resource deltas, never a synthetic quality score.

## Rollout

Phase 1 is advisory/shadow routing: compute MINIMA decisions alongside the current route and record disagreement without changing execution. This establishes a baseline and catches policy mismatches.

Phase 2 enables MINIMA for M0-M3 only after parity tests pass.

Phase 3 enables M4-M6 routing after cognitive/specialist regression checks.

Phase 4 enables M7-M8 gating only after parallelism, research, offline-survival, and authority tests pass.

A phase is promoted only through measured evidence; a green build alone is insufficient.

## Non-goals for v1

- replacing Kernel_AI;
- replacing AURA;
- inventing a new memory format;
- changing the Epistemic Fuse semantics;
- changing evidence levels;
- automatic dependency installation;
- automatic LAN/cloud fallback;
- repository-wide refactoring unrelated to MINIMA;
- optimizing for minimum LOC at the expense of readability or verification.

## Acceptance

MINIMA v1 is complete only when it is implemented, tests demonstrate route ordering and fail-closed behavior, the existing LOLA full-chain/stack checks still pass, shadow-mode comparisons have inspectable evidence, and enabled routes demonstrate equal-or-better correctness/evidence/security with reduced work on workloads where a cheaper path is applicable.
