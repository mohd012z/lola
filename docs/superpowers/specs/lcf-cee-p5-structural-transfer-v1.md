# P5 Structural Transfer Gate + P0–P4 Registration

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), sections 14–15. The thread's decision point freezes the first
deliverable at P0–P4 (S0: CIR → SQLite logical store → Blackboard → five
deterministic CEE operators → S0 smoke) with **P5 structural transfer** as the
decisive gate:

> Teach `battery → fuse → motor`. Test `source → breaker → pump`, then
> `hydraulic supply → valve → actuator`. Critical gate: **the solution must
> survive renamed entities.** If not, STOP — do not continue into neural
> learning.

PR #121 (`feat/lcf-cee-s0`) implemented P0–P4 / S0 (5 modules + S0 smoke,
1044 tests green) but left two gaps against the repo's own invariants.

## Gap 1 — the five new modules are registered nowhere (CI blind)

`lola_cir.py`, `lola_cognitive_store.py`, `lola_cognitive_blackboard.py`,
`lola_cee.py`, `lola_lcf_cee_smoke.py` appeared in none of the three required
places, so the Toolchain smoke check never compiles them, `--stack-verify`
never imports them, and no CLI smoke exposes them.

### RED evidence (probe before fix, `probe_p5_red.py`)

```
registration .github/workflows/toolchain-check.yml: 0/5 needles present - NONE -
registration lola_stack_verify.py: 0/5 needles present - NONE -
registration lola.py: 0/2 needles present - NONE -
import lola_structural_transfer: MISSING
S0 keys: [...  no transfer/rename/role ...]
asserts name-invariance: False
RED gaps proven: 5
```

## Gap 2 — the P5 decisive gate was not built

S0 proves causal diagnosis on one fixed naming (`battery/fuse/motor`). It does
not prove the operator follows **structure** (DEPENDS_ON topology + role
position of the abnormal node) rather than literal names — which is exactly the
claim the thread says must be proven before any neural work.

## Fix

- **`lola_structural_transfer.py`** (new): a `Chain` builder for the canonical
  SOURCE→PROTECTION→LOAD DEPENDS_ON topology; `diagnose()` reuses the existing
  `lola_cee.causal_trace_upstream` operator; `run_structural_transfer_smoke()`
  teaches `battery/fuse/motor` and transfers to `mains/breaker/pump` and
  `hydraulic_supply/valve/actuator` (9 distinct names, verified zero overlap),
  plus two fail-closed controls (unobserved → UNKNOWN, two protection paths →
  AMBIGUOUS).
- **`tests/test_lola_structural_transfer.py`** (new, 6 tests).
- **Triple registration** of the five P0–P4 modules:
  - `.github/workflows/toolchain-check.yml`: 6 files into BOTH the push and
    pull_request `paths` lists, the `py_compile` list, and two new smoke steps
    (`--lcf-cee-smoke`, `--structural-transfer-smoke`).
  - `lola_stack_verify.py`: 5 modules into `_MODULES`; two new stages
    `_lcf_cee_ok` / `_structural_transfer_ok` into the stages map.
  - `lola.py`: `--lcf-cee-smoke` and `--structural-transfer-smoke` flags +
    handlers.

## GREEN evidence (exact command output)

- Compile gate over all `.py` (skipping `.git/.lola-tools/node_modules/build/
  dist/__pycache__/android/app`): `compile gate: OK`
- Full suite: `1050 passed, 16 subtests passed in 9.41s` (was 1044, +6 tests)
- `python lola.py --lcf-cee-smoke` → PASS; `python lola.py
  --structural-transfer-smoke` → PASS
- `python lola.py --stack-verify` → `passed: True`, new stages
  `{'lcf_cee': True, 'structural_transfer': True}`, new modules all `True`,
  `failed_stages: []`, `missing_modules: []`
- Re-ran probe → `RED gaps proven: 0`, `P5 rename-invariance + fail-closed: OK`
- Structural-transfer smoke output: teach `motor→fuse` (ROOT_CAUSE),
  transfer_a `pump→breaker` (ROOT_CAUSE), transfer_b `actuator→valve`
  (ROOT_CAUSE), `no_name_overlap: true`, `fail_closed_unknown: true`,
  `fail_closed_ambiguous: true`, `neural_calls: 0`, `external_calls: 0`,
  `network_required: false`.

## Real-scale note

The transfer proof runs over a single in-memory SQLite `CognitiveStore` with
four 3-node chains (12 entities, 8 relations). It is a structural contract
proof, not an index/codec that needs a 100+ real-file run; the S0 and P5
operators are exercised against distinct name sets to bound the claim to
"the operator follows topology, not names."

## Deferred (recorded, not built — per the thread's sequencing)

P6 immune/evidence integration (quarantine/lineage/temporal validity), P7
Adaptive Execution Fabric (device profiler/routing, simulation-first), P8
trusted edge (TaskState→CandidateIR, phone fuse boundary), P9 neural fallback
(tiny encoder → optional GGUF, Gap Package in), P10 Knowledge Compiler, P11
learn-once/reuse proof. These stay out of scope for this PR.

Merge/close is Fatah's call.
