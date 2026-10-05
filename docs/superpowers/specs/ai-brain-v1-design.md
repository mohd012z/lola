# LOLA AI Brain v1 — Design Specification

**Status:** Draft for owner review  
**Date:** 2026-10-05  
**Target repository:** `mohd012z/lola`  
**Base:** `main`

## 1. Purpose

Create a usable, local-first cognitive runtime that can understand a task, consult a model when useful, plan bounded work, use authorized capabilities, check observed results, answer with evidence, and preserve only governed learning.

“Brain” describes software coordination. It does not imply consciousness or human-like experience.

## 2. Current repository findings

The current `main` branch contains the New LOLA deterministic pipeline, interaction gateway, KIP envelopes, evidence bus, epistemic fuse, role derivation and learning governor. The runtime loop decides order and routes; its documentation assigns actual agent/skill execution to its caller.

Two blockers must be resolved before this is presented as a working AI brain:

1. In `lola_cognitive_entry.py`, caller-supplied `external_hits` can be converted into IDs treated as observation-grade when an idea is frozen. A source label or model output must not by itself become a verified observation.
2. `GgufLocalEngine.kt` currently reports that native inference is not linked. The Android provider shell is not yet a working local model engine.

The cognitive fabric also describes L1–L5, while New LOLA describes an L0–L8 cognition ladder. Their relationship must be explicitly defined or consolidated.

## 3. v1 scope

### Included

- One canonical task lifecycle shared by CLI and Android/provider adapters.
- Model-provider contract for local-first generation and optional external advice.
- Typed, provenance-carrying evidence and independent verification rules.
- A planner/executor boundary with capability-scoped actions.
- Observation and prediction-error feedback into the task state.
- Durable episode records and governed memory promotion.
- Deterministic offline tests plus measured provider integration tests.

### Excluded from v1

- Claims of consciousness, self-awareness or unrestricted autonomous action.
- Automatically training model weights from conversation.
- A permanent swarm of agents.
- Image, audio or video cognition beyond existing isolated utilities.
- Unbounded shell, network, filesystem or device access.

## 4. Target data flow

```mermaid
flowchart TD
    A["CLI or Android input"] --> B["Gateway: identity, session, scope"]
    B --> C["KIP task envelope"]
    C --> D["Executive: state, gaps, plan"]
    D --> E["Local model or deterministic skill"]
    E --> F["Proposal with model provenance"]
    F --> G["Permissioned capability executor"]
    G --> H["Observed result and typed evidence"]
    H --> I["Verifier: claim binding, contradiction, expected delta"]
    I -->|Verified| J["Answer and episode record"]
    I -->|Mismatch or insufficient evidence| D
    J --> K["Memory candidate: promote, retain, reject"]
```

External model use is optional. LOLA records an initial hypothesis before external research, labels external output as inference, and does not treat model agreement as independent evidence.

## 5. Component contracts

### 5.1 Task envelope

Carry a stable task ID, actor/session/transport, objective, constraints, requested output, trust class, capability scope, and provenance. Normalize input once; downstream modules consume the same envelope.

### 5.2 Cognitive state

Maintain objective, known facts, unknowns, assumptions, contradictions, hypotheses, selected plan step, expected state delta, observed state delta, budget and stop reason. Keep hot-path state small; store detailed events separately.

### 5.3 Model provider

Expose provider ID, locality, model/build identity, health, resource limits and a structured generation result. A model result is always a **proposal**. Local-only mode must fail clearly if unavailable; external fallback requires an explicit routing policy and visible user choice.

### 5.4 Evidence record

Every evidence item has a typed source (user claim, model inference, external document, direct observation, test result), source locator, content digest, collection time, task ID, claim IDs, reliability metadata and validation state. Only valid observation/test records can satisfy verification, and only when bound to the claim they support.

### 5.5 Planner and executor

The planner returns a structured action proposal with purpose, required capability, exact scope, expected delta and stop conditions. The executor separately checks authority and executes the action. Record these states independently: `PROPOSED`, `AUTHORIZED`, `EXECUTED`, `OBSERVED`, `VERIFIED`.

Model text is never executable instruction. Default-deny applies to side effects. Read-only operations may be permitted by narrow policy; destructive or external actions require an explicit approval signal.

### 5.6 Verifier

Compare expected and observed deltas; validate evidence type and claim binding; detect contradictions, stale results, missing results and tool errors. A failed or inconclusive check returns a named gap to the executive rather than allowing a solved state.

### 5.7 Memory and learning

Write append-only task/episode events with provenance. Retrieval returns source and confidence metadata. Convert an episode into a candidate memory only after independent verification. Promotion requires reproducible transfer to an unseen related case and regression success. Support quarantine, expiry, correction and rollback. Conversation repetition alone is not corroboration.

## 6. Safety and resource invariants

- No model, user or tool can assert its own output as verified.
- Capability availability does not grant execution authority.
- Unknown actors, trust mismatches, missing scopes and invalid evidence fail closed.
- Remote output remains inference until checked against evidence.
- Every task has bounded model calls, time, memory and action count, with a stop reason.
- Secrets are excluded from prompts, logs, durable episodes and benchmark fixtures.
- Local-first behavior is observable; external routing is disclosed.
- Each provider call and tool call records model/tool identity and outcome.

## 7. Build sequence

1. **Evidence integrity:** replace string-only external hits at the fuse boundary with typed evidence records; add negative tests for model claims, user claims, invalid locators, unbound claims and contradictions.
2. **Canonical runtime contract:** consolidate the two cognition-level vocabularies; define task, plan, action, observation and result schemas.
3. **Model-backed proposal generation:** wire the provider interface into the executive; implement and verify one provider path; preserve deterministic S0 operation without a model.
4. **Bounded execution:** add a narrow capability executor and independent observation/verification path; begin with read-only tools.
5. **Episode retrieval and learning:** connect durable event records to task context; enforce candidate/quarantine/promotion lifecycle.
6. **Cross-platform integration:** connect CLI first, then Android; complete local GGUF native inference as a separate adapter with explicit resource limits.
7. **Evaluation:** run end-to-end adversarial, failure-recovery, transfer, regression, offline and device-resource suites.

## 8. Acceptance criteria

- An unknown actor or unauthorized scope is denied before model calls and tool execution.
- A source name, model answer, user claim or repeated copy cannot alone make a claim verified.
- A valid observation can verify only the claim it is bound to.
- A model outage leaves the deterministic/local S0 path usable and reports degraded capability honestly.
- A tool action records proposal, authorization, execution result and independent observed outcome separately.
- Mismatch, contradiction, timeout and missing evidence return the task to investigation or escalate; none silently become success.
- Restart/replay preserves episode ancestry and evidence provenance without duplicate promotion.
- Promotion is rejected unless transfer and regression checks pass.
- CLI and Android adapters produce equivalent task/evidence semantics.
- Benchmarks report task success, false-verified rate, regression rate, calls, latency, memory and energy/resource measurements separately.

## 9. Verification plan

Before calling v1 complete:

- Unit-test each contract and state transition.
- Run offline full-chain tests with no model/network.
- Run provider contract tests against a fake provider, then measured local inference.
- Run adversarial evidence tests and prompt-injection tests.
- Run tool timeout, denial, partial-output and crash-recovery tests.
- Run transfer and regression benchmarks on fixed model/build and hardware identities.
- Build/install the Android artifact and verify actual local inference; a successful APK build alone is not proof of inference.
- Report evidence-backed GREEN/RED status per acceptance criterion.

## 10. Known decisions to confirm in review

- v1 should implement a single executive with bounded skills; role labels do not imply autonomous agents.
- Local model inference is the primary provider target; remote providers are optional advisors.
- The first executor should be read-only and narrowly scoped. Side-effecting capabilities are a later expansion.
- This specification does not authorize merging code to `main`; implementation should proceed on feature branches after the spec and implementation plan are approved.
