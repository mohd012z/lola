# Running the first live prospective transfer (Tiny-to-Beast, Phase B)

Date: 2026-10-03. Study source: Anam's "tiny but beast, all in 1"
architecture brief — gap #6. The prospective preregistration
(`fixtures/prospective_transfer_prereg_v1.json`,
`docs/prospective-transfer-prereg-v1.md`) is **sealed** on main:
status `SEALED_AWAITING_HOLDOUT`, `holdout_revealed = false`,
`blind_holdout_claim = false`. This runbook is the operating procedure
for the moment a real holdout exists. **Nothing in this document is a
result.** A result exists only after a Phase-B evaluation passes against
the sealed anchor, and a *negative* result is equally valid evidence.

## What "beast" means here (claim ceiling)

The sealed v1 pass contract, in full:

- transfer distance **T2 or greater** (exact/near-exact replay cannot
  masquerade as generalization);
- **same model** and **same hardware identity** as the baseline;
- **sovereign** learned run (no external AI);
- **verified** baseline AND learned outcomes (Law 1: verified by
  observation-grade evidence, never by assertion);
- at least one **intellectual-level downshift**;
- learned **action delta of at most -1** vs baseline (cheaper to solve);
- **zero** regression failures; **no** false-solved outcome;
- **no** hypothesis/evaluator/selection/threshold change after reveal.

Until an eligible holdout is observed and evaluated, the system's status
is exactly `AWAITING_HOLDOUT`. The tiny-beast property is then a
**proven** property of one specific measured climb, not a description.

## The pipeline (all commands exist on main)

```
Phase A (done, sealed)          Phase B (this runbook)
─────────────────────           ────────────────────────
--prospective-transfer-prereg   1. OBSERVE   --prospective-holdout-observe <event>
      SEALED_AWAITING_HOLDOUT        (review-only; never selects/locks)
                                   2. ELIGIBILITY  human gate (criteria below)
                                   3. LOCK      --prospective-holdout-lock
                                       (digest-bound, reviewer + before-evidence)
                                   4. MEASURE   baseline trial + learned trial
                                       (fixed model/hardware; record every axis)
                                   5. EVALUATE  --prospective-transfer-result <file>
                                       (reads the sealed anchor, real git ancestry)
                                   6. RECORD    result is a fact: pass OR fail
```

### 1. Observe (automated, review-only)

```bash
python lola.py --prospective-holdout-observe <github_workflow_run.json> \
    --holdout-observation-output fixtures/holdout_observation_$(date +%Y%m%d).json
```

Emits evidence **only** for `OBSERVED_REVIEW_REQUIRED`. It deliberately
never selects or locks: the moment a machine could pick the holdout,
selection bias would be possible.

### 2. Eligibility (human gate — the sealed rule, verbatim)

The holdout is the **first eligible naturally occurring LOLA defect after
the preregistration anchor** that:

1. creates an observable CI, runtime, integration, or behavior failure;
2. has independently verifiable before/fix evidence;
3. is **not** benchmark-authored or intentionally injected;
4. is **not** documentation-only;
5. is **not** a benchmark fixture created for this test;
6. is **not** merely the same-origin continuation of a training incident.

Known-outcome selection and cherry-picking are forbidden by the sealed
contract. Two people review eligibility and both record their names in
the lock. If the first eligible defect fails the pass contract, that
**negative result is the result** — it is recorded, and no second
holdout is selected.

### 3. Lock the selection (digest-bound)

```bash
python lola.py --prospective-holdout-lock <selection-lock.json>
```

The lock document carries: the selection identity, the reviewer(s), the
**before-reveal** evidence digest, the chronology (lock created strictly
after the anchor merge, strictly before any baseline/learned run), and a
digest binding it to the sealed preregistration. The validator refuses a
lock that post-dates any measurement evidence or that alters the
selection after creation.

### 4. Measure both trials (fixed identities)

Run the baseline and the learned run with the **exact** model build and
hardware profile frozen in the preregistration (no "same family"
substitutions). Record, per trial:

| axis | source |
|------|--------|
| `task_id`, `family` | the defect + its family (unchanged across trials) |
| `transfer_distance` | T-rung of the unseen variant |
| `model_id`, `hardware_id` | exact build / profile strings |
| `verified` | Law-1 verification evidence, per trial |
| `intellectual_level` | ladder rung that actually closed it (L0-L8) |
| `actions`, `escalations` | counted from the trace, not estimated |
| `tokens`, `wall_time_ms` | measured, not estimated |
| `external_ai_used` | sovereign flag (must be `false`) |
| `regression_failures` | full suite delta after the learned run's fix |

Both trials as a `baseline`/`learned` JSON pair (shape:
`fixtures/tiny_beast_benchmark.example.json`), then sanity-check the
pair semantics:

```bash
python lola.py --tiny-beast-benchmark fixtures/<name>_phase_b_pair.json
```

### 5. Evaluate against the sealed anchor

Build the Phase-B result document referencing:

- the **preregistration merge commit SHA** (the anchor);
- the **Phase-A contract digest** (sealed `seal_sha256`);
- the **evaluator blob SHA** frozen in Phase A;
- the selection lock digest from step 3;
- both trials from step 4;
- `blind_holdout_claim = false` **always** (a pass can *earn* the claim
  through the validator; it never declares itself).

```bash
python lola.py --prospective-transfer-result fixtures/<name>_phase_b_result.json
```

The evaluator reads the preregistration from the **prior Git state** at
the referenced anchor — not from the working tree — and verifies
ancestry against real local Git history (no trust flag in the honest
path: `trust_ancestry_flag` is for test scaffolding only). Editing the
hypothesis, evaluator, selection policy, or thresholds in the same change
that reveals the holdout invalidates prospective/blind status; the
evaluator enforces this, and this runbook does not work around it.

### 6. Record

- **Pass:** the claim ceiling rises by exactly what the contract
  authorized — prospective T2 transfer for *that* defect family on
  *those* identities. It does not become "LOLA is generally a beast."
  Each new family/identity pair needs its own evaluation.
- **Fail:** record the negative result with the reasons the evaluator
  emitted. The system stays `AWAITING_HOLDOUT` for the *next* eligible
  defect only if the contract's selection rule permits another; v1's
  "first eligible" rule does not — a failed first holdout is a terminal
  Phase-B result for this registration.

## Anti-faking invariants (why the pipeline is shaped this way)

1. **Seal before reveal** — the contract digest exists before any
   holdout does; reveal cannot retroactively fit the contract.
2. **Review-only observe** — the machine sees failures but cannot
   select; selection is a human, digest-bound, chronology-checked act.
3. **Prior-state reading** — Phase B is judged against Git history, not
   against whatever the working tree currently says.
4. **Failure is a valid result** — the only outcome that is *not* valid
   is a silently discarded one.
5. **Ceiling, not marketing** — a pass claims one measured climb; the
   word "beast" is earned per (family, identities) pair.

## What is NOT yet built (honest scope)

- **L5/L6/L7 adapters** (the actual small-model run layer): landed as
  the dispatch *contract* (`lola_model_tiers.py`, this PR) — registration
  = visibility, same-rung-only fallback, network + budget gates. The
  adapter functions themselves are caller-bound by design; binding a real
  small local model as L5 is a separate, explicit decision (it changes
  the "tiny" from a structural property to a measured one).
- **A real holdout**: the entire reason Phase B is `AWAITING_HOLDOUT`.
  The pipeline cannot be "completed" early without defeating its own
  purpose; the first eligible naturally-occurring defect is the only
  input it will accept.
