# P17 — Android native runtime: the on-device cognitive runtime

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` — §25 "P17 — Android
native runtime"; the phase ladder:

```text
Phase A  SQLite / structured prototype   → prove cognition
Phase B  optimize indexes                → prove performance
Phase C  design binary .LCF              → prove storage/runtime
Phase D  **Android native runtime**
```

And the on-device claim this phase must make concrete:

```text
"Structured knowledge + CEE can perform useful cognition **without GGUF**."
```

## What P17 is (and is not)

The Kotlin GGUF *inference* bridge (`GgufLocalEngine` / `GgufNativeBridge`,
the session's own track) runs the **neural** model on-device. What Phase D was
still missing on the Python side is the **cognitive runtime that runs on the
device**: it loads a **P16 `.lcf`**, executes the **P15 bytecode** under the
**mobile resource envelope**, and **routes honestly** per the **P18 (S10)
ownership policy** + the device **capability vector** + its **dynamic state**
(thermal / battery / RAM / network) — reusing the already-proven
`lola_adaptive_execution` ladder (L0–L8). It composes P16 + P15 + P18 + the
adaptive ladder; it invents nothing new and re-derives no cognition.

## The architectural split it enforces

* **The CEE is the L0 deterministic agent.** It runs on **every** device (no
  model, no NPU) with **0 neural calls**. For every workload class the P18
  benchmark assigned to LCF (factual / procedural / technical reasoning /
  transfer), the on-device CEE answers directly — this is *"cognition without
  GGUF"*, made concrete and measured on-device.
* **GGUF is the L5/L7 neural agent.** For the one class the CEE **cedes**
  (free language), the runtime routes it down the existing ladder to the
  cheapest **feasible** neural agent — local GGUF (L5) when the device can
  run it, else cloud (L7) — and it **respects the dynamic state**: thermal
  throttling blocks L5, low uncharged battery blocks L5, no local GGUF blocks
  L5/L6, no network blocks L7. The CEE never claims to have answered a class
  it ceded (`outcome` is `None` on the routed path).

## The mobile envelope

Only the **skill (LBCO) segment** of the `.lcf` is decoded and held — not the
graph, not the whole file. `segments_loaded` is the skill-payload byte count,
strictly less than `lcf_bytes` (the P16 power package is 396 B; the runtime
holds the 86-B skill segment). This is P16's *"don't load the entire .lcf"*
rule applied at runtime.

## `lola_android_runtime.py`

* `workload_owner(cls) -> str` — who OWNS a class, per the P18 S10 benchmark
  (cached; the benchmark is the source of truth).
* `build_power_lcf() -> bytes` — the real P16 `.lcf` (P16's own builder).
* `CognitiveRuntime(lcf_bytes, device_profile, *, max_instructions,
  max_call_depth, thermal/battery/charging/ram/network overrides)`.
  * `.run(workload, observations) -> RuntimeResult` — routes to the owner:
    LCF-owned → execute the P15 VM on the file's bytes (0 neural calls);
    GGUF-owned → `route_gap("cognition.neural", …)` → cheapest feasible agent.
  * `.set_thermal(bool)`, `.set_battery(pct, charging)` — mutate dynamic state
    (the device got hot / battery dropped) without a new profile.
* `RuntimeResult` — `executed_on` ("cee" | "gguf_agent:<id>" | "routed:<esc>"),
  `outcome/action/diagnosis` (CEE verdict), `cee_neural_calls`,
  `route_neural_involved`, `route_level/agent`, `escalation`, `blocked`,
  `segments_loaded`.
* `run_android_runtime_smoke()` — 8 checks.

## The controlled on-device result

| device / state | LCF class (e.g. technical_reasoning) | ceded class (free_language) |
|---|---|---|
| mid_phone | **CEE (L0)**, 0 neural, verdict STOP/reset_breaker | **L5 local_tiny_gguf** (neural) |
| weak_phone (no local GGUF) | **CEE (L0)**, 0 neural | **L7 cloud_frontend** (L5/L6 blocked `NO_LOCAL_GGUF`) |
| mid_phone + thermal throttling | **CEE (L0)**, 0 neural (unaffected — no model) | **L7 cloud** (L5 blocked `THERMAL_THROTTLING`) |
| mid_phone + battery 5%, uncharged | CEE (L0) | L5 blocked `LOW_BATTERY` → cloud |
| mid_phone + battery 5%, **charging** | CEE (L0) | **L5 local_tiny_gguf** (charging overrides the battery gate) |

The CEE verdict from the runtime is **identical** to the P15 VM run directly
on the same file bytes (no re-derivation); a tiny instruction budget is a
`CognitiveVMError`, not a hang.

## Verification

- RED probe `probe_p17_red.py`: module absent → **0 gaps** after (ownership,
  on-device 0-neural execution, ceded-class routing on mid/weak phones,
  thermal gating, envelope, CEE==P15-VM, sandbox, smoke).
- `tests/test_lola_android_runtime.py`: **14 passed**.
- `python lola.py --android-runtime-smoke` → `passed: true` (8/8).
- `--stack-verify` green (`android_runtime` stage). Triple-registered:
  `lola.py` flag + handler, `toolchain-check.yml` (paths ×2, compile, smoke),
  `lola_stack_verify.py` (_MODULES, stage, results).
- Sovereign: stdlib-only, zero model calls (the GGUF is *routed to*, not run,
  in this process — its execution is the Android bridge's job).

## Where it lands

Branch `feat/lcf-android-runtime-p17` off **main** (P12–P16 + P18 merged,
`0a83641`). This is the last rung of the lcf cognitive track's §25 list:
**P0–P18 are now all implemented.** The P17 here is the *cognitive* on-device
runtime (CEE + routing); the Kotlin GGUF *inference* bridge remains the
session's track — P17's `route_gap` output is exactly the handoff contract that
bridge consumes (the L5 `local_tiny_gguf` / L7 `cloud_frontend` decisions).
