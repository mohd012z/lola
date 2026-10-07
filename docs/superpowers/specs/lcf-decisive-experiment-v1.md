# North-Star Test — The Decisive Smoke Experiment (thread section 24)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 24, the capstone after the cognitive stack.

## The contract (section 24, verbatim)

```text
Training: 20 different verified technical episodes. Compile them.
Remove: internet, external AI, GGUF.
Test: 20 unseen problems:
    5 exact structural variants
    5 renamed entities
    5 changed topology
    5 counterexample/exception cases
Measure: solution accuracy, causal accuracy, evidence correctness,
transfer distance, false-solved rate, unknown rate, active nodes,
rules executed, RAM, latency, neural calls = 0
Most important: False-solved must remain extremely low.
A system that correctly says UNKNOWN is preferable to one that
confidently solves 18/20 but invents two answers.
```

## What it proves

The whole P7–P12 arc pays off in one scorecard: competence learned **once**
with external intelligence, stored locally (P12), and then exercised on an
**unseen** set with the internet/cloud/GGUF **physically off** (P11 sealed
gate) — and the thing that matters most is that it *declines* when it doesn't
know instead of *inventing*.

It **builds on the proven machinery, never beside it**:
* P11 `IntelligenceGate` + `learn_once` — one counted external-intelligence
  call per domain during training, then the gate seals (channels off).
* P10 `compile_knowledge` / `run_skill` / `_rename` + value-map — the local
  competence, its evaluator, and explicit key/value renaming for transfer.
* P12 `pack_graph`/`unpack_graph` + `compile_skill_bytecode` — the same
  competence survives binary packed-graph LCF and a tiny bytecode VM that
  must reproduce `run_skill`'s verdicts exactly.

## The corpus (deterministic, stdlib)

* **Training: 20 verified episodes** over 3 domains — power (7: 4 SUCCESS
  with signature `breaker_state=tripped` + unanimous `reset_breaker`, 2 FAILED
  with a different breaker state), network (7: uplink down → `restore_uplink`),
  cooling (6: valve closed + no flow → `open_valve`).
* **Test: 20 unseen problems, 5 per variant:**
  * structural — same domain, fresh instances (expected: applied);
  * renamed — the cooling skill transferred to `valve_ctrl` via explicit KEY
    AND VALUE maps (`valve_state→valve_position`, `flow→flow_low`,
    `closed→shut`, `none→absent`); transfer distance = 4;
  * topology — same domain, extra downstream symptom key present
    (`battery_backup`, `dns_timeout`, `alarm_raised`); the discriminator
    signature must still be caught;
  * counterexample — 4 declined (signature differs → another root cause; a
    confident answer = FALSE SOLVE) + 1 honest UNKNOWN (the discriminating
    key is missing → `unobserved`, not a solve).

## Scorecard (actual run, 2026-10-07)

| metric | value |
|---|---|
| solution accuracy | **1.0** (20/20) |
| causal accuracy | **1.0** |
| evidence correctness | **1.0** |
| **false-solved** | **0** (rate 0.0 — "extremely low", stated honestly) |
| false-declined | 0 |
| unknowns / unknown rate | 1 / 0.05 (the honest UNKNOWN, correctly declined) |
| transfer distance (mean) | 4.0 (5 renamed problems, explicit maps) |
| active nodes (mean checks) | 1.65 |
| rules executed (steps) | 56 |
| RAM (peak) | ~20 MB (ru_maxrss, reported honestly, not fabricated) |
| latency | <1 ms (test phase) |
| **neural / network / gguf calls in test** | **0 / 0 / 0** (gate sealed, counters byte-identical) |
| training intelligence calls | 3 (one per domain, then sealed) |

North-star gate: `false_solved == 0`, `solution_accuracy ≥ 0.95`,
`causal_accuracy == evidence_correctness == 1.0`, zero test-time
intelligence, all P12 round-trips lossless → **PASS**.

## P12 round-trip (in the same run)

For every domain: pack the skill's causal graph → unpack → identical
(nodes+edges, CRC-verified), conditions/diagnosis/recovery reconstructed, and
the cognitive bytecode VM reproduces `run_skill`'s verdict on all
structural/counterexample problems of that domain (0 mismatches).

## Verification

- RED probe `probe_decisive_red.py`: 6 gaps before (module absent) → **0 after**
  (all behavioral: scorecard, corpus shape, renamed maps, P12 round-trip,
  determinism).
- `tests/test_lola_decisive_experiment.py`: **15 passed** (corpus shapes,
  full scorecard, sealed training, round-trips, determinism, per-problem
  semantics: counterexample-declined, honest-unknown, renamed-transfer,
  topology, truth parser, metrics defaults).
- `python lola.py --decisive-experiment` → `passed: true`.
- `--stack-verify` green (`decisive_experiment` stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only; the only "intelligence" is P9's counted engine seam
  during training; the test phase is provably intelligence-free.

## Milestone framing (section 23)

Section 23's milestone ladder: L4 = "learn externally once → reuse without
neural". This experiment is the L4 proof at scale (3 domains, 20/20 unseen,
zero false-solves) with the P12 storage/bytecode layer shown lossless.
L5 (broad workload replacement of tiny GGUF) remains "uncertain / not
required" per the thread — and is the only rung not yet claimed.
