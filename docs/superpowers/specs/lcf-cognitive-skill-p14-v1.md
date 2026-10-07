# P14 — Cognitive Skill Compiler (executable competence, not text)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` — §25 "P14 —
cognitive skill compiler"; §9 "New LOLA Skill Object"; §10 "Skill lifecycle";
§11 "Skill fork instead of corruption"; §12 "Skill networks"; §34 "compile
competence, not text"; §35 "Cognitive Skill representation … can later
compile to cognitive bytecode".

## What P14 is (and is not)

P14 takes the **competence P10 already extracts** from episodes
(`CandidateSkill`) and compiles it into the full **§9 CognitiveSkill object** —
*executable competence*, not a paragraph of instructions. It builds **on** the
proven stack and never re-derives competence:

* **P10 `CandidateSkill`** — the source (conditions, exceptions, diagnosis,
  recovery, provenance). P14 does not re-learn it.
* **P12 cognitive bytecode** — the skill's operator program compiles to the
  P12 `LBCO` bytecode (§35: "This can later compile to cognitive bytecode").

## The §9 Skill Object

```text
id, activation_conditions, required_inputs, preconditions, operators[],
decision_points[], evidence_requirements[], termination_conditions,
failure_conditions, recovery[], exceptions[], validated_transfer_level,
maturity, version, provenance, program
```

`compile_cognitive_skill(candidate) -> CognitiveSkill` fills every field from
the P10 candidate: activation conditions = the P10 discriminating conditions
(data, not text); required inputs = the keys that must be observed; recovery =
the unanimous action that worked; provenance = the training episode ids + the
`compiled_by:P14/vN` lineage.

## The §35 STEP program

Each skill exposes an inspectable operator plan: `PRECONDITION k = v` for every
activation condition, `STEP observe k` for each required input, a `STEP
diagnose` + `STEP recover`, then `STOP` (verified causal divergence) and the
`FAIL` (insufficient evidence) terminal. This is the executable procedure the
thread shows as the example skill.

## Execution (deterministic, fail-closed)

`run_cognitive_skill(skill, observations)` returns exactly one of:

| outcome | meaning |
|---|---|
| `STOP` | all required inputs observed **and** the activation gate holds → solved (cause + recovery action + evidence) |
| `FAIL` | a required input is **unobserved** → insufficient evidence — the honest answer, preferred over a confident invention |
| `ACTIVATION_NOT_MET` | everything is observed but a condition fails → declined |

This is the north-star discipline from the decisive experiment (§24): the
system *declines* or *says unknown* rather than inventing.

## §10 lifecycle (maturity is data, skills are not immutable)

```text
CANDIDATE -> OBSERVED -> REPEATED -> GENERALIZED -> T0 -> T1 -> T2 -> T3 -> MATURE
on regression: DEMOTE -> REPAIR / FORK / RETIRE
```

`Maturity` is an ordered enum; `advance_maturity` only moves forward (and raises
on a backward step); reaching T0..T3 lifts `validated_transfer_level`;
`demote(skill, to=...)` lowers maturity on the **same skill id** and marks it
`DEMOTED` (a regression is not a new skill); `retire` marks `RETIRED`.
Everything returns a new immutable object — the original is never mutated.

## §11 fork instead of corruption

When a skill regresses under a specific configuration, do **not** rewrite it
globally. `fork_skill(skill, guard={...})` creates a guarded child: new id,
`version+1`, maturity **restarts at CANDIDATE**, the guard becomes an extra
activation condition, and `parent`/`provenance` record the lineage. The child
only fires under its guard; the parent keeps working unchanged — this prevents
catastrophic overgeneralization. `on_regression` returns the decision
(`FORK` when config-specific, `REPAIR` otherwise); it never silently rewrites.

## §12 skill networks

`CognitiveSkillNetwork(root, subskills=...)` composes independently reusable
subskills instead of one giant `diagnose_everything`. `names()` reports the
root plus any distinct subskills (the root is not double-counted).

## §35 -> P12 bytecode

`to_bytecode(skill)` compiles the activation conditions to `CHECK` ops, the
diagnosis to `DIAGNOSE`, and the recovery to `RECOVER`, returning a P12
`BytecodeProgram` (`LBCO` magic). Deterministic; the recovery action and the
discriminating CHECK survive into the executable program.

## Verification

- RED probe `probe_p14_red.py`: 6 gaps before → **0 after** (all behavioral:
  §9 field set, §35 program, STOP/FAIL/ACTIVATION_NOT_MET, ladder+advance,
  fork, demote, bytecode, network, determinism).
- `tests/test_lola_cognitive_skill.py`: **20 passed**.
- `python lola.py --cognitive-skill-smoke` → `passed: true` (12 checks).
- `--stack-verify` green (`cognitive_skill` stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only, zero model calls, deterministic.

## Where it lands

Branch `feat/lcf-cognitive-skill-p14` stacked on `feat/lcf-live-knowledge-p13`
(#147), keeping the lcf track linear:
**#142 (P12) → #143 (north-star) → #147 (P13) → this (P14)**. Merge bottom-up;
merge = Fatah's call. Next rung after this: **P15 — Cognitive Bytecode/VM**
(the full VM, not just the P12 encoding).
