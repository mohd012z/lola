# P6 — Immune/Evidence Admission Gate (external → trusted boundary)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 16:

> **P6 — immune/evidence system.** Integrate existing Evidence Bus and
> Epistemic Fuse. Add: quarantine, lineage, temporal validity, scope,
> conditional contradiction.
> **Gate: false external information cannot reach trusted knowledge.**

## What already existed on main (verified, not re-built)

| P6 element | existing module | state |
|---|---|---|
| quarantine | `lola_quarantine_release_gate.py`, `lola_knowledge_lifecycle.py` (QUARANTINED state) | present |
| lineage | `lola_evidence_lineage.py` (DAG + `independent_roots`), `lola_lineage_experience.py` | present |
| evidence bus | `lola_evidence_bus.py` (evidence-wins verdict, pollution guard) | present |
| epistemic fuse | `lola_epistemic_fuse.py` (Law 1 mechanical: OBSERVED / NO_EVIDENCE / CONTRADICTION / USER_CLAIM_ONLY / UNBOUND_EVIDENCE) | present |

Missing (the actual gap): nothing binds external evidence to a **time** and
**scope** at the admission boundary, so (a) a stale observation passes the fuse
as `OBSERVED`, (b) an expired or out-of-scope contradiction is indistinguishable
from an active one (any contradiction CUTs), (c) a multi-citation claim from a
single external lineage root inflates trust past the fuse, and (d) no module
composes these into the single external→trusted decision point.

## RED evidence (probe before fix, `probe_p6_red.py`)

```
import lola_immunity_admission: MISSING
stale external observation verdict: PASS OBSERVED
contradiction verdict: CUT CONTRADICTION
fuse signature: ['contradictions', 'evidence_ids', 'observation_evidence_ids', 'verified']
RED gaps proven: 3
 - no external->trusted admission gate exists (lola_immunity_admission missing)
 - existing fuse admits a STALE external observation (no temporal validity)
 - fuse has no scope/time parameters — conditional contradiction inexpressible
```

## Fix — `lola_immunity_admission.py`

Single fail-closed gate `admit_external_claim(claim, *, now, admitted_scopes,
lineage=None, allow_unscoped=False, min_independent_origins=2)`:

1. **temporal validity** — `valid_from`/`valid_until` on the claim and on each
   contradiction, evaluated against an injected `now` (deterministic, no wall
   clock). Stale → `EXPIRED`, future → `EFFECTIVE_FUTURE`.
2. **scope binding** — claim must carry a scope present in `admitted_scopes`
   (unscoped denied by default, `allow_unscoped` opt-in). Mismatch →
   `SCOPE_MISMATCH`.
3. **lineage independence** — a verified multi-citation claim must resolve to ≥
   `min_independent_origins` distinct lineage roots via the existing
   `EvidenceLineageGraph.independent_roots`; one root dressed as many citations
   → `LINEAGE_INFLATED`; multi-citation with no graph → `LINEAGE_UNPROVEN`.
4. **conditional contradiction** — only contradictions that are both in time
   and in scope (or global, `scope=""`) reach the fuse; expired/out-of-scope
   ones are **neutralized** (recorded in `neutralized_contradictions`, never
   silently dropped).
5. **epistemic fuse** — the existing `epistemic_fuse` is the final verified-state
   gate, invoked with only the active contradictions. Its CUT reasons flow
   through unchanged.

Outcome: `ADMITTED` (trusted=True) only when every gate passes a verified claim;
`UNVERIFIED` (trusted=False) for non-verified claims passing through;
`QUARANTINED` (trusted=False, sorted reasons) for every rejection. Defaults
deny. Zero neural/external calls, no network.

Composed (not duplicated): `epistemic_fuse`, `EvidenceLineageGraph`/
`EvidenceNode`; quarantine semantics match `lola_quarantine_release_gate`
(reject with reason, no silent admission).

## GREEN evidence (exact command output)

- Compile gate over all `.py` (skip `.git/.lola-tools/node_modules/build/dist/
  __pycache__/android/app`): `compile gate: OK`
- New unit tests: `tests/test_lola_immunity_admission.py` → `17 passed`
- Full suite: `1067 passed, 16 subtests passed in 8.31s` (was 1050, +17)
- `python lola.py --immunity-smoke` → PASS; smoke battery: all 8 scenarios true
  (true_external_admitted, stale_external_quarantined,
  conditional_contradiction, lineage_inflation_rejected, unscoped_denied,
  unverified_not_trusted, lineage_unproven_denied, deterministic),
  `neural_calls: 0`, `external_calls: 0`, `network_required: false`
- `python lola.py --stack-verify` → `passed: True`, new stage
  `immunity: True`, `missing_modules: []`, `failed_stages: []`
- Triple registration: `lola_immunity_admission.py` present in BOTH toolchain
  push and pull_request path lists, the py_compile list, and the
  `--immunity-smoke` step (YAML parses; 25 steps total); module in
  `_MODULES`; CLI flag + handler in `lola.py`.
- Re-run of `probe_p6_red.py` → `GATE OK`, `RED gaps proven: 0`, exit 0.

## Real-scale note

The gate is a pure decision function over injected data (claims, lineage graph,
scopes, `now`) — no parser/index/codec — so the scenario battery (8 cases +
determinism) is the appropriate validation; no 100+ real-file run applies.

## Deferred (P6 remainder, recorded)

Full Evidence Bus wiring into the blackboard (cross-claim verdict flow),
quarantine→release lifecycle integration with `lola_quarantine_release_gate`
state transitions, and per-scope admission policy files. Not built here.

Merge/close is Fatah's call. Stacked on #121 (P0–P5); the P6 module itself
depends only on main modules, so it is order-safe either way.
