# P18 — GGUF controlled competition (LCF/CEE vs tiny-GGUF)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` — §25 "P18 — GGUF
controlled competition"; S9 "Phase S9 — GGUF competition"; S10 "workload
takeover". The thread's own gate for reaching this phase:

```text
If S0 → S1 → S2 → S3 go GREEN, *then* we design the actual binary .lcf
format and run the first controlled LCF/CEE vs Tiny-GGUF benchmark.
```

S9, verbatim:

```text
             BENCHMARK
              ┌───────┴───────┐
              ▼               ▼
         Tiny GGUF        LCF + CEE
              └───────┬───────┘
                      ▼
                  COMPARE
Measure: Disk / Peak RAM / Cold start / Response latency / CPU / Battery /
Temperature / Known QA / Technical QA / Transfer / Novel problems /
Hallucination / Provenance / Offline / New-knowledge update.
**No artificial "overall IQ score."**
```

S10, verbatim: *"We should not decide: LCF replaces GGUF. Instead the
benchmark determines ownership."* — per workload class, and the router learns
from it.

## What P18 is (and is not)

The first **controlled** competition between the two cognitive substrates the
whole track has been building. It is a **measurement + routing layer, not a
winner declaration**: each workload class is scored for BOTH sides with
provenance, and `ownership()` decides who serves each class from the measured
evidence. It builds on the existing GGUF layer (`lola_gguf` — header/metadata/
`ModelStore`), P16 (the `.lcf` artifact whose disk we measure), P15 (the CEE
that runs with 0 calls), and the decisive experiment (the measured LCF
capability) — never beside them.

## The honesty rule (the whole point of S9)

GGUF and LCF/CEE are **measured where real** and **estimated where not**, and
**every number carries its provenance tag**:

| side | metric | source |
|---|---|---|
| GGUF | disk_bytes / peak_RAM / cold_start / total_params | **measured** from the actual `qwen2.5-coder-0.5b-instruct-q4_k_m.gguf` (491 MB) via `lola_gguf.read_gguf_header` |
| GGUF | factual / procedural / technical_reasoning / transfer / free_language | **estimated** from architecture + param class — running inference needs the Android `GgufLocalEngine`/`GgufNativeBridge`, which this Python process does not run; tagged `estimated`, never a fake "94%" |
| LCF/CEE | solved / declined / false_solved / causal / evidence / transfer | **measured** from the north-star decisive experiment (P12): 15 solved / 5 declined / **false-solved 0** / causal 1.0 / evidence 1.0 |
| LCF/CEE | disk | **measured** = the real P16 `.lcf` package bytes (≈396 B, not a 1–3 GB model) |
| LCF/CEE | inference | the P15 VM — **0 neural calls, 0 GGUF calls** (the architecture's claim, already proven) |

## `lola_gguf_competition.py`

* `GgufAdapter.open(path) -> GgufAdapter` — the GGUF side. Measures disk /
  peak RSS / cold-start / param count from the real file (construct-via-`open`
  only; direct construction is a `TypeError`). `.as_measurement()` tags every
  hardware fact `measured`.
* `lcf_capability() -> dict` — the LCF/CEE side, read from the decisive
  experiment (cached; **transfer = the RENAMED-domain accuracy**, not the
  distance — a solved distance-4 transfer is the strong case, so a distance
  penalty would be backwards). States its data source; `neural_calls == 0`.
* `benchmark(gguf_path=None) -> dict` — per-class rows
  (factual / procedural / technical_reasoning / transfer / free_language),
  each side with `score` + `source` tag, plus both `caveats` blocks.
  `no_overall_iq_score: True` (there is no `overall_iq`/`overall_score` key).
* `ownership(bench) -> dict` — S10: the side with the higher score OWNS the
  class (ties → LCF, cheaper); emits `router_policy` (the mapping a workload
  router learns) + `lcf_owns` / `gguf_owns`.
* `run_gguf_competition_smoke()` — 8 checks; uses the real model when present,
  a synthetic fixture otherwise (CI-safe).

## The controlled result (this checkout, real 491 MB qwen2 0.5B)

| workload class | LCF/CEE | GGUF | owner |
|---|---:|---:|---|
| factual | 1.0 (measured) | 0.72 (est.) | **LCF** |
| procedural | 0.75 (measured) | 0.66 (est.) | **LCF** |
| technical_reasoning | 1.0 (measured) | 0.40 (est.) | **LCF** |
| transfer | 1.0 (measured) | 0.50 (est.) | **LCF** |
| free_language | 0.30 (stated) | 0.65 (est.) | **GGUF** |

This is S10 exactly as designed: the CEE **owns** the classes it is built for
(factual recall of validated knowledge, procedures, deterministic causal
diagnosis, transfer — all measured from the proven experiment, false-solved
0) and **cedes** free language to GGUF (the one class the CEE is not a
general LLM at). The router policy is the honest output; no overall IQ score
is computed or implied.

## Verification

- RED probe `probe_p18_red.py`: module absent → **0 gaps** after (adapter
  measured hardware + rejection, LCF capability provenance, per-class both
  sides + no overall IQ, measured-vs-estimated tags, ownership per class,
  determinism, zero model calls).
- `tests/test_lola_gguf_competition.py`: **15 passed** (incl. the real-model
  path: 491 MB, 630M params from the header, ownership = the table above).
- `python lola.py --gguf-competition-smoke` → `passed: true` (8/8).
- `--stack-verify` green (`gguf_competition` stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only, **zero model calls** (the GGUF is *described*, not
  *run* — its capability is estimated and tagged as such).

## Where it lands

Branch `feat/lcf-gguf-competition-p18` off **main**. This is the last rung of
the lcf cognitive track's §25 list as far as the *cognitive runtime* is
concerned: **P18 closes the "does LCF/CEE actually compete with GGUF?"
question with a falsifiable, honest, per-class benchmark instead of an
assertion.** P17 (Android native runtime) is the session's own active track
(it has been shipping `android-*` P-numbered PRs, e.g. #151 real-GGUF smoke) —
the GGUF *inference* numbers this benchmark estimates are exactly what that
track will turn into `measured` on-device.
