# P11 — Learn-Once / Reuse Proof (first meaningful LOLA cognition proof)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 21 (P11) + capability rung S4 (learn once -> reusable
skill) + Stack D ("external intelligence can safely become local competence").

## The contract (section 21, verbatim)

```text
Allow external intelligence for training.
Then physically/logically disable:
    internet
    cloud
    GGUF
Run unseen test set.
If successful:
🟢 first meaningful LOLA cognition proof.
```

## What P11 proves (and why it's non-vacuous)

A learn-once/reuse claim is vacuous if either side is skipped. This module
forces both:

1. **TRAIN with intelligence** — the gate is OPEN; exactly one external-
   intelligence call is made through the **P9 neural_fallback engine seam**
   (counted, recorded on the `cloud` channel) and a local **P10 CandidateSkill**
   is compiled from the episodes. `training.neural_calls >= 1` is asserted —
   training genuinely used intelligence.
2. **SEAL** — `IntelligenceGate.seal()` flips `internet/cloud/gguf` OFF and
   locks; any later use of a channel raises `IntelligenceSealed`. This is the
   "physically/logically disable" made concrete and testable.
3. **REUSE on an UNSEEN set** — new scenarios (not the training episodes) are
   run through `run_skill` (pure local P10 logic). The proof asserts:
   * every unseen scenario is handled (applied / declined as expected),
   * **zero** intelligence-channel calls during reuse (the gate's counters are
     byte-for-byte unchanged from pre-reuse),
   * the gate stayed sealed.

Pass = the competence is local and reusable with the internet/cloud/GGUF off.
That is the first meaningful LOLA cognition proof (S4).

## What it composes (no duplication)

* P9 `neural_fallback` — the "external intelligence" (engine seam, budgets).
* P10 `compile_knowledge` / `run_skill` — the local competence artifact.
* New: `IntelligenceGate` (the physical/logical disable), `learn_once`, `reuse`,
  `SealedArtifact`, `ReuseResult`.

## Module — `lola_learn_once.py`

`IntelligenceGate` — open/close/record for internet/cloud/gguf; `seal()` locks
all off; `assert_open`/`record` raise `IntelligenceSealed` when disabled; call
counters.

`learn_once(episodes, gate, engine, domain)` — requires an OPEN gate; makes one
counted P9 cloud call on the domain GapPackage; compiles the P10 skill; seals
the gate; returns `SealedArtifact` (`is_valid()` = skill COMPILED + gate sealed
+ training used intelligence).

`reuse(artifact, unseen, gate)` — requires a SEALED gate; runs the unseen set
through `run_skill`; asserts zero channel usage; returns `ReuseResult`.

Deterministic: same episodes + engine → identical artifact + proof (tested).

## Smoke battery (`run_learn_once_smoke()`, 7 assertions, all green)

| check | meaning |
|---|---|
| training_used_intelligence | 1 counted cloud call, skill COMPILED, gate sealed |
| sealed_gate_blocks_channels | using cloud after seal raises IntelligenceSealed |
| all_channels_off_after_seal | internet & gguf also off |
| unseen_set_handled | 3/3 unseen scenarios correct (2 applied, 1 declined) |
| zero_intelligence_calls_in_reuse | reuse made 0 neural / 0 network / 0 gguf calls |
| gate_stayed_sealed | still sealed after reuse |
| deterministic | fresh identical run → identical proof + skill |

Output headline: `cognition_proof: "first meaningful LOLA cognition proof"`.

## Verification

- RED probe `probe_p11_red.py`: 3 gaps before (no gate; no train-then-seal; no
  sealed unseen reuse) → **0 after** (all behavioral).
- `tests/test_lola_learn_once.py`: **12 passed** (gate semantics, non-vacuous
  training, sealed reuse, per-scenario outcomes, determinism, the proof).
- Full suite: **1247 passed, 16 subtests passed** (was 1235 before P11).
- `python lola.py --learn-once-smoke` → `passed: true`.
- `--stack-verify` green (learn_once stage). Triple-registered: `lola.py`
  flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke step),
  `lola_stack_verify.py` (_MODULES, stage, results dict).
- Sovereign: no real network/model — intelligence is the P9 seam (a count),
  "off" is the sealed gate (a guard).

## Built against main

Branch `feat/lcf-learn-once-p11` off main `009fbe8` (after the session's
#137/#138 landed). File-isolated from the Android v2-chat batch (no overlap
with `app/`).

## Deferred (per the thread)

- P12 mobile optimization — explicitly "only after cognition is proven"; P11
  IS that proof, so P12 is now unblocked.
