# P8 — Trusted Edge (portable TaskState / CandidateIR, server-never-writes boundary)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 18 (P8 trusted edge) + section 10 (TaskState /
CandidateIR contract).

## The contract (section 18, verbatim)

```text
phone
   ↓
authenticated edge
   ↓
TaskState
   ↓
remote agent
   ↓
CandidateIR
   ↓
phone fuse

The server never modifies trusted memory directly.
That's a non-negotiable security boundary.
```

## Gap proven (RED probe `probe_p8_red.py`, 3 gaps)

Main (and the P0–P7 stack) already had: `lola_interaction_gateway`
(phone-local), `lola_epistemic_fuse`, `lola_immunity_admission` (P6),
`lola_capability_envelope`, `lola_cognition_ladder`. But:

1. no trusted-edge round trip existed (no `lola_trusted_edge`);
2. no portable `TaskState` contract (section 10's field set) anywhere;
3. no `CandidateIR` return contract for remote agents.

i.e. the phone had no wire-able task object to send, no candidate object to
receive, and no enforcement of "the edge proposes, the phone disposes."

## What P8 adds

### `lola_task_state.py` — portable TaskState
Section 10's field set, frozen: `task_id, goal, required_capability, cir,
context, known, unknown, constraints, hypotheses, evidence_refs,
failed_attempts, proof_state, reasoning_state, privacy, budget`. Canonical
`to_dict`/`to_json` (sorted keys, frozensets as sorted lists) so two equal
TaskStates serialize identically — this is what crosses the wire.
`privacy ∈ {PUBLIC, LOCAL_ONLY, PRIVATE, SENSITIVE}`; `proof_state ∈
{OPEN, PARTIAL, PROVED, FALSIFIED, UNKNOWN}`. `round_trip()` is identity.

### `lola_candidate_ir.py` — CandidateIR return contract
The remote agent's answer: `candidate_id, task_id, claim, origin, status,
evidence_refs, provenance`. `status ∈ {PROPOSED, VERIFIED_CLAIMED, REFUTED}`;
`origin ∈ {EDGE, CLOUD, DEVICE, HUMAN}`. `asserts_verified` is True only for
`VERIFIED_CLAIMED`. A CandidateIR is NOT trusted knowledge — it is a
candidate that must still pass the phone's fuse + admission.

### `lola_trusted_edge.py` — the round trip + boundary
`trusted_edge_round_trip(task, edge_token, edges, remote_agent, now,
admitted_scopes, lineage, trusted_memory, phone_commit, remote_writes)`:

1. **AUTHENTICATE** — the presented token must match a registered edge;
   unknown token → `REFUSED_UNAUTHENTICATED`, untrusted class →
   `REFUSED_UNTRUSTED`, non-AVAILABLE → `REFUSED_UNAVAILABLE`. No fuse runs.
2. **SEND** — TaskState as a canonical dict (wire hop counted, not made).
3. **REMOTE AGENT** — a caller-supplied seam `dict -> CandidateIR`; it never
   receives write access to trusted memory.
4. **RETURN** — the CandidateIR must reference the task
   (`REFUSED_TASK_MISMATCH`) and its provenance must name the authenticated
   edge (`REFUSED_PROVENANCE`).
5. **PHONE FUSE** — a `VERIFIED_CLAIMED` candidate runs through the existing
   `epistemic_fuse` + P6 `admit_external_claim`, exactly like a local claim:
   a remote "verified" without observation-grade evidence is CUT
   (`NO_EVIDENCE`) and QUARANTINED, not trusted. A `PROPOSED` candidate
   carries back as UNVERIFIED.
6. **ADMIT + COMMIT** — only an ADMITTED candidate is committed, and only
   through the phone-side `phone_commit` seam. The remote never writes.
7. **REMOTE WRITE REFUSAL** — any `remote_writes` the edge attempted are
   recorded as refused (`trusted_memory_writes` is a refusal log, not applied
   writes) and never mutate `trusted_memory`.

Deterministic: `now` and tokens are injected; no wall clock, no network, no
model calls.

## Smoke battery (`run_trusted_edge_smoke()`, 9 scenarios, all green)

| scenario | result |
|---|---|
| authenticated + verified-with-observation → ADMITTED, phone alone commits | pass |
| verified-without-observation → CUT (`NO_EVIDENCE`), not trusted | pass |
| remote direct write → refused; memory unchanged by remote | pass |
| unauthenticated (wrong token) → `REFUSED_UNAUTHENTICATED`, no fuse | pass |
| quarantine-class edge → `REFUSED_UNTRUSTED` | pass |
| candidate references wrong task → `REFUSED_TASK_MISMATCH` | pass |
| PROPOSED candidate → UNVERIFIED, not trusted | pass |
| deterministic (same input → identical result) | pass |
| TaskState / CandidateIR round-trip identity | pass |

## Verification

- RED probe `probe_p8_red.py`: 3 gaps before, **0 after** (gap 3 is
  *behavioral*: a remote write is refused, memory is mutated only by the
  phone, and the smoke's own remote-write scenario is green).
- `tests/test_lola_trusted_edge.py`: **22 passed** (contracts + auth +
  binding + fuse grade + boundary + determinism + smoke).
- Full suite: **1106 passed, 16 subtests passed** (was 1084 on P7).
- `python lola.py --trusted-edge-smoke` → `passed: true`.
- Triple-registered: `lola.py` flag + handler, `toolchain-check.yml`
  (paths ×2, compile, smoke step), `lola_stack_verify.py` (_MODULES ×3,
  `_trusted_edge_ok` stage, results dict).
- Sovereign: `network_calls: 0`, `neural_calls: 0`.

## Stacked on P7

Base = `feat/lcf-adaptive-execution-p7` (PR #123). Reuses P6
`admit_external_claim` + main `epistemic_fuse` — no duplication.

## Deferred (per the thread)

- P9 neural fallback (tiny encoder, then optionally tiny GGUF; neural engine
  receives a **Gap Package**, not unlimited cognitive control) — next slice.
- P10 knowledge compiler; P11 learn-once/reuse proof.
- Real transport (mTLS / signed tokens) — the seam here is in-memory and
  deterministic; the wire encoding is the canonical JSON already produced.
