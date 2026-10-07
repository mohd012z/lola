# P15 — Cognitive Bytecode/VM (execute the bytes, prove it first)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` — §25 "P15 —
Cognitive Bytecode/VM"; §36 "Cognitive VM is increasingly plausible"; §37
"But don't implement VM yet".

## The contract (sections 36 + 37, verbatim)

```text
LCF SKILL -> COMPILER -> COGNITIVE BYTECODE -> LOLA VM

Instruction examples:
LOAD_GOAL, FETCH_CAUSES, EXPAND_UPSTREAM, MATCH_STATE, ASSERT_EVIDENCE,
CREATE_HYPOTHESIS, FALSIFY, BRANCH_UNKNOWN, CALL_SKILL, EMIT_GAP, RETURN

This could execute extremely cheaply on mobile CPU.
```

```text
Section 37 — Order:
    prove semantic correctness   BEFORE   runtime optimization.
    Otherwise a very fast VM will simply produce wrong answers faster.
```

## What P15 is (and is not)

A strict, sandboxed **interpreter for LBCO bytecode that executes the actual
bytes** (no re-parsed Python objects, no re-run of the compiler). Its first
and hardest duty, per §37, is **semantic equivalence**: for every one of the
20 decisive-experiment problems, running the bytes must return the same
verdicts as the already-proven reference (P14 `run_cognitive_skill`). Speed
(instructions counted) is *reported*, never optimized at the cost of that
equivalence. It builds on P12 (the bytecode container) and P14 (the
reference semantics) — never beside them.

## Two bytecode versions, one container (LBCO)

* **v1 — P12 skill bytecode** (`CHECK / DIAGNOSE / RECOVER / HALT`). The VM
  runs these byte-for-byte and reproduces P14's trichotomy exactly:
  unobserved key → `FAIL` (honest), mismatched key → `ACTIVATION_NOT_MET`
  (declined), all checks hold → `STOP` (solved; action emitted).
* **v2 — the §36 causal instruction set** (`LOAD_GOAL, FETCH_CAUSES,
  MARK, CREATE_HYPOTHESIS, MATCH_STATE, ASSERT_EVIDENCE, FALSIFY,
  BRANCH_UNKNOWN, EMIT_GAP, CALL_SKILL, RETURN, HALT`). A v2 program is a
  prologue (`LOAD_GOAL` / `FETCH_CAUSES` / `EMIT_GAP`) followed by
  `MARK … RETURN` **hypothesis blocks** — a deterministic **causal
  tournament**: test each hypothesis in order; `MATCH_STATE` /
  `ASSERT_EVIDENCE` verify or falsify the current one; a falsified
  hypothesis advances to the next `MARK`; **all falsified → `UNKNOWN`**
  (the honest answer — never an invention); `RETURN` = verified → `STOP`.

## Composition — `CALL_SKILL`

A nested program (a v1 skill, or another v2 program) runs under the same
sandbox and same observation set: its `STOP` verifies the enclosing
hypothesis (action/diagnosis propagate up); its `FAIL` /
`ACTIVATION_NOT_MET` / `UNKNOWN` **falsifies** it with a `skill_<name>:…`
reason. This is §12's "skill networks" made executable, and §29's
"no callback recursion" made a sandbox bound.

## The sandbox (correctness first)

* **instruction budget** — `max_instructions` (default 100k); exceeded →
  `CognitiveVMError`.
* **call depth** — `max_call_depth` (default 16); a self-calling program is
  an error, not a hang.
* **strict decoder** — magic, version, per-version op legality (a v2 op in a
  v1 program is rejected), truncation, missing HALT, and trailing bytes all
  → `CognitiveVMError`. A corrupted LBCO is an **error, never a wrong answer**.

## `lola_cognitive_vm.py`

* `decode_program(bytes) -> (version, [(op, args)])` — strict LBCO decode.
* `assemble_causal([(op, *args)], hypotheses) -> bytes` — v2 encoder
  (HALT-terminated); `disassemble(bytes)` — the inverse.
* `CognitiveVM(programs: name->bytes, hypotheses, entry, budgets)`.
* `run(name, observations) -> VMResult(outcome, action, diagnosis, goal,
  evidence, falsified, gaps, instructions, nested_calls)`.
* `run_cognitive_vm_smoke()` — 8 checks.

## Verification

- RED probe `probe_p15_red.py`: 8 gaps before → **0 after** (all behavioral:
  20-problem equivalence, strict decode, tournament verify/falsify/unknown,
  two-branch tournament, EMIT_GAP/BRANCH_UNKNOWN/FALSIFY, CALL_SKILL,
  disassemble+det, sandbox).
- `tests/test_lola_cognitive_vm.py`: **18 passed**.
- **§37 proof (the headline)**: `equivalence_bytes_equal_p14_reference_20_problems`
  — the byte-level VM returns the identical outcome **and** action as the
  P14 reference on all 20 decisive-experiment problems (including the
  honest-UNKNOWN and the renamed-domain transfer).
- `python lola.py --cognitive-vm-smoke` → `passed: true` (8/8).
- `--stack-verify` green (`cognitive_vm` stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only, zero model calls, deterministic (no wall clock,
  no network, no dict-order dependence).

## Where it lands

Branch `feat/lcf-cognitive-vm-p15` off **main** (the P12–P14 stack is already
merged, `8dde695`). Next rung after this: **P16 — binary `.lcf`** (the
durable container format; P12 already ships the packed-graph + LBCO encodings,
P16 makes the on-disk `.lcf` file format + versioning).
