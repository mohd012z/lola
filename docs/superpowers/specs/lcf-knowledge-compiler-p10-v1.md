# P10 — Knowledge Compiler (compile competence, not text)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 20 (P10) + section 34 ("Knowledge Compiler should
compile competence, not text").

## The contract

**Section 20:** the hardest part —
```
episodes -> common structure -> exceptions -> candidate skill
         -> transfer -> regression
```
"This is where LOLA becomes genuinely different."

**Section 34:** bad = 100 episodes → summarize → big text blob.
Good = 100 episodes → structure → common causal topology → exceptions →
decision points → discriminating tests → failure recovery → **SKILL**
(e.g. `diagnose_interrupted_dependency`). "That is what belongs in LCF."

## Gap proven (RED probe `probe_p10_red.py`, 3 gaps)

Main already had `lola_experience_compiler.py` (preprocessing: dedup +
independent-origin provenance via `lola_repeated_episode`) — but no
competence-level compiler: no causal-topology/conditions extraction, no
candidate skill, no run/transfer, no regression gate.

## What P10 adds — `lola_knowledge_compiler.py`

`compile_knowledge(episodes, domain) -> CandidateSkill`:
1. **Common structure** — observation keys constant across all successes.
2. **Exceptions** — each failure episode's exact deviation from the success
   constants (`ExceptionRecord`).
3. **Discriminating tests / decision points** — success-constant keys that
   deviate in a failure (the causes to check).
4. **Causal topology** — ordered `TopologyLink`s: discriminators first
   (role=`discriminator`), then constant context (role=`context`).
5. **Failure recovery** — the unanimous success action; non-unanimous or
   absent → `INCOMPLETE` (fail closed).
6. **Steps** — executable `check → diagnose → recover` procedure.

`CandidateSkill` is frozen, serializable (`to_dict`), and carries
`independent_origins` from the existing `compile_experience` provenance.

`run_skill(skill, scenario)` — evaluates the conditions against a scenario's
observations: all must be present (else `unobserved`) and matching (else
`condition_not_met`); domain must match; `INCOMPLETE` skills never apply.

`transfer_skill(skill, name_map, scenario)` — compiles the skill with an
explicit observation-name mapping (data, not magic) and runs it; the target
domain need not be a known domain.

`run_regression(skill, episodes) -> RegressionReport` — re-runs the skill on
its origin episodes: success episodes must be handled; a success episode the
skill cannot handle is a REGRESSION (honest — flagged, not silently passed).
`NO_REGRESSION` when clean.

## Smoke battery (`run_knowledge_compiler_smoke()`, 8 scenarios, all green)

| scenario | result |
|---|---|
| compiles competence (topology + conditions + steps), not text | pass |
| <2 successes / zero successes → INCOMPLETE (fail closed) | pass |
| runs on scenario → applied, recovery action returned | pass |
| condition not met → declines, no false recovery | pass |
| transfers to unseen domain via explicit mapping | pass |
| regression clean on origin episodes | pass |
| regression detected when a success episode is unhandled | pass |
| deterministic (compile invariant to episode order) | pass |

## Verification

- RED probe `probe_p10_red.py`: 3 gaps before, **0 after** (gap 2 behavioral:
  skill runs and transfers; gap 3 behavioral: regression gate fires correctly).
- `tests/test_lola_knowledge_compiler.py`: **15 passed**.
- Full suite: **1136 passed, 16 subtests passed** (was 1121 on P9).
- `python lola.py --knowledge-compiler-smoke` → `passed: true`.
- `--stack-verify` green (knowledge_compiler stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results dict).
- Sovereign: stdlib-only, zero model calls, deterministic.
- Reuses P0's `lola_experience_compiler.compile_experience` for provenance —
  no duplication.

## Stacked on P9

Base = `feat/lcf-neural-fallback-p9` (PR #125). The compiled CandidateSkill is
inspectable competence that plugs into the existing knowledge lifecycle /
rollback journal / verified-transaction modules on main.

## Deferred (per the thread)

- P11 learn-once/reuse proof (allow external intelligence for training, then
  physically/logically disable internet/cloud/GGUF, run unseen test set — the
  "first meaningful LOLA cognition proof").
- P12 mobile optimization (only after cognition is proven).
