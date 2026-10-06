# P9 — Neural Fallback (Gap Package, tiny encoder, prose -> CandidateIR)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 19 (P9) + section 30 (fallback preserves state) +
section 31 (external answer becomes CandidateIR).

## The contracts

**Section 19 (P9):** only here introduce a **tiny encoder**, then optionally a
tiny GGUF. The neural engine receives a **Gap Package, not unlimited cognitive
control**. Measure `neural_calls / tokens / latency / RAM / energy`.

**Section 30:** if CEE escalates to a neural model, don't send the whole
conversation — send a Gap Package:
`GOAL / KNOWN / UNKNOWN / CONSTRAINTS / EVIDENCE / FAILED_ATTEMPTS /
REQUESTED_CAPABILITY / number`. Budgets `max_retries / max_reasoning_depth /
max_external_calls` are enforced.

**Section 31:** the model returns prose → immediately normalize to a
CandidateIR (`claims / hypotheses / suggested actions / assumptions`) →
**discard the prose from the reasoning path**. CEE consumes structured
candidates. "This prevents the neural model from taking over LOLA's cognitive
state."

## Gap proven (RED probe `probe_p9_red.py`, 3 gaps)

Main had `lola_gguf.py` (file-level GGUF parse/store, 770l) and
`lola_model_tiers.py` (tier resolution) — but no GapPackage contract, no tiny
encoder with the mandated measure set, and no neural-fallback path that bounds
the engine's input and normalizes its output.

## What P9 adds

### `lola_gap_package.py` — portable GapPackage
Section 30's exact 8-field set, frozen: `goal, known, unknown, constraints,
evidence, failed_attempts, requested_capability, number`. Canonical `to_dict`/
`to_json` (sorted, order-invariant) — `to_dict()` is the ONLY thing the engine
may see (no reasoning state, no memory, no task graph). `number >= 1`;
`requested_capability` must be a dotted snake identifier.

### `lola_tiny_encoder.py` — bounded tokenizer + deterministic measures
Encodes a GapPackage into a bounded token stream (hard `max_tokens` cap,
`truncated=True` when capped) and produces the section-19 measure set:
`tokens, latency_ms, ram_bytes, energy_joules`. Latency/energy are pure
functions of token count (injected constants — a simulation, reproducible);
RAM is the canonical-JSON byte size. The encoder itself makes **zero neural
calls**; the real neural step is the caller-provided seam below.

### `lola_neural_fallback.py` — the fallback path
`neural_fallback(gp, engine=..., budgets=..., task_id=...)`:
1. **Budget gate first** — `max_external_calls == 0` → `BUDGET_EXHAUSTED`,
   engine never called, `neural_calls=0` (fail closed).
2. **Encode** the gap (tiny encoder); the engine receives ONLY `gp.to_dict()`.
3. **Engine seam** `dict -> str` — the "neural" step is swappable; this module
   makes no neural/network calls, `neural_calls` counts seam invocations.
4. **Normalize** prose → CandidateIR via `normalize_prose` (section 31):
   `CLAIM:/HYPOTHESIS:/ACTION:/ASSUMPTION:` lines → structured fields in
   `provenance`; the engine's prose is NOT stored as evidence
   (`evidence_refs=()`) and NOT carried on the result (`raw_prose is None`).
   Unparseable prose → `REFUTED` candidate with the first line as claim
   (nothing silently lost).
`reasoning_path` carries structured fields only (`claim:`, `hypothesis:`,
`action:`, `assumption:`) — no raw prose.

## Smoke batteries

`run_tiny_encoder_smoke()` — 5 scenarios: encodes with positive measures,
bounded truncation (max_tokens=2 → 2 tokens, truncated), deterministic,
monotone in content, positive measures. All green.

`run_neural_fallback_smoke()` — 6 scenarios: package-only input + prose →
CandidateIR + prose discarded, budget-zero fails closed (0 calls), engine
error fail-closed, unparseable prose → REFUTED, measures present,
deterministic. All green.

## Verification

- RED probe `probe_p9_red.py`: 3 gaps before, **0 after** (gap 3 behavioral:
  engine receives only `gp.to_dict()`, prose → CandidateIR, prose discarded,
  `max_external_calls=0` → 0 calls).
- `tests/test_lola_neural_fallback.py`: **15 passed** (GapPackage contract,
  encoder measures/bounds, normalization, package-only boundary, budgets,
  fail-closed, determinism, wire round-trip).
- Full suite: **1121 passed, 16 subtests passed** (was 1106 on P8).
- `python lola.py --neural-fallback-smoke` → `passed: true` (both batteries).
- `--stack-verify` green (neural_fallback stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES ×3, `_neural_fallback_ok` stage).
- Sovereign: zero real neural/network calls — the engine is a seam;
  `neural_calls` is a count, not a call.

## Optional tiny GGUF (deferred)

The thread says "then optionally: tiny GGUF." `lola_gguf.py` already provides
file-level GGUF parse/store on main. The seam in `neural_fallback` (a
`dict -> str` function) is exactly where a tiny-GGUF inference step plugs in
later without touching this module's contract. Not built here to keep P9
minimal per the thread's ordering.

## Stacked on P8

Base = `feat/lcf-trusted-edge-p8` (PR #124). Reuses P8's `CandidateIR` for the
normalization target — the neural answer enters the same candidate/fuse/admission
path as a remote edge answer.

## Deferred (per the thread)

- P10 knowledge compiler; P11 learn-once/reuse proof.
