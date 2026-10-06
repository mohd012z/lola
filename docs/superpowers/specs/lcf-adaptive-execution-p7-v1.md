# P7 — Adaptive Execution Fabric (device-adaptive routing, simulation-first)

Source: ChatGPT share `6ac4d176-4d1c-83ec-90fa-a75d78bbabc5` ("Compare AI
Architecture"), section 17 (P7) + sections 5–6 (capability vector / dynamic
state) + 7 (execution levels / RESTRICTED_LOCAL) + 9 (agent capability
contract):

> Implement DeviceProfiler / RuntimeMonitor / CapabilityRegistry /
> ExecutionEstimator / ThermalGovernor / NetworkProfiler / AgentRegistry.
> **Start with simulation** — weak_phone.json / mid_phone.json / high_phone.json /
> home_server.json — **verify routing before touching real hardware.**

## What already existed on main (verified, not re-built)

- `lola_cognition_ladder.py` — the L0–L8 hierarchy + "smallest capability
  wins" for the intelligence axis.
- `lola_model_tiers.py` — cost-rank tier resolution (L5/L6/L7),
  never-automatic upward escalation, remote-requires-network.
- `lola_capability_envelope.py` — reachable-level surface for a runtime
  profile (L5/L6 appear only with imported GGUF, L7 only with network).
- AURA device modules (`lola_aura_device_benchmark*`, `_qualification`,
  `_engine_profile`) — **image-engine specific** (backend/dimensions/
  artifact validation), not the cognition routing policy.

Missing (the actual gap): nothing binds a **device capability vector +
dynamic state** (battery, thermal, available RAM, edge reachability, network)
to the routing decision. The envelope has no battery/thermal axis, so the
same device under different conditions would get the same policy; there is no
RESTRICTED_LOCAL policy boundary at the router; and there is no agent
registry with per-gap cost selection ("which agent closes THIS gap most
efficiently", not "biggest model").

## RED evidence (probe before fix, `probe_p7_red.py`)

```
import lola_adaptive_execution: MISSING
battery in envelope: False
thermal in envelope: False
simulation device profiles in fixtures/: NONE
RED gaps proven: 3
 - no device-adaptive execution router exists
 - capability envelope has no battery/thermal axes (same dynamic state = same policy)
 - no weak_phone/mid_phone/high_phone/home_server simulation profiles
```

## Fix — `lola_adaptive_execution.py`

`route_gap(required_capability, vector, state, policy, agents)`:

- **DeviceVector** — independent axes (cpu_cores, ram_mb, gpu, npu,
  storage_free_mb, supports_local_gguf, trusted_edge_reachable, network).
  Deliberately NOT collapsed to a single device score (section 5).
- **RuntimeState** — dynamic conditions (battery_percent, charging,
  thermal_throttling, available_ram_mb, network_available). The same vector
  under different state routes differently (section 6).
- **ExecutionPolicy** — hard hierarchy L0→L1→L2→(L5/L6)→L3→(L4/L7)→L8 with a
  RESTRICTED_LOCAL boundary that blocks L3/L7 (section 7); plus local-neural
  preconditions (thermal, low battery, RAM, charging policy).
- **AgentCapability** registry — per-agent id/location/ladder_level/
  capabilities/cost_rank; the **cheapest AVAILABLE agent** at the smallest
  feasible permitted level wins (section 9); unavailable agents are skipped,
  never guessed.
- **Trusted edge (L3) is a private link, not the public network** — only
  cloud (L4/L7) sets `network_required`.
- No permitted level closes the gap → **HUMAN (L8)** if permitted, else
  **NO_AGENT** (fail-closed; never a silent pick).

**Simulation profiles** in `fixtures/adaptive_execution/{weak_phone,
mid_phone,high_phone,home_server}.json` — the exact four the thread names;
`load_profile` reads them relative to the module (CWD-independent smoke),
`run_adaptive_smoke` runs a 10-scenario battery over them with
`hardware_touched: false`.

Composed, not duplicated: ladder levels + tier cost semantics mirror
`lola_cognition_ladder` / `lola_model_tiers` / `lola_capability_envelope`;
no hardware probe (a `DeviceProfiler` that reads real sensors is the
P7→hardware step, explicitly deferred — this is the simulation-first slice).

## GREEN evidence (exact command output)

- Compile gate over all `.py` (skip `.git/.lola-tools/node_modules/build/
  dist/__pycache__/android/app`): `compile gate: OK`
- New unit tests: `tests/test_lola_adaptive_execution.py` → `17 passed`
- Full suite: `1084 passed, 16 subtests passed in 8.24s` (was 1067, +17)
- `python lola.py --adaptive-execution-smoke` → PASS; battery: 10/10
  scenarios (weak deterministic local; weak neural → cloud L7 with
  L5:NO_LOCAL_GGUF blocked; mid neural → local L5; **same mid phone
  hot+15% battery → L7** (policy changed by dynamic state, not device);
  high phone smallest-capability L5 beats edge L3 beats cloud L7;
  RESTRICTED_LOCAL blocks L3+L7 (POLICY_RESTRICTED_LOCAL recorded);
  home server local L6 beats cloud; unavailable gap → HUMAN L8;
  human-not-permitted → NO_AGENT; determinism), `hardware_touched: false`,
  `neural_calls: 0`, `external_calls: 0`, `network_required: false`
- Smoke verified CWD-independent (run from /tmp → passed: True)
- `python lola.py --stack-verify` → `passed: True`, new stage
  `adaptive_execution: True`, `missing_modules: []`, `failed_stages: []`
- Triple registration: `lola_adaptive_execution.py` + the 4 fixture JSONs in
  BOTH toolchain push and pull_request path lists, the py_compile list, the
  JSON-manifest validation step, and the `--adaptive-execution-smoke` step
  (YAML parses; 26 steps total); module in `_MODULES`; CLI flag + handler in
  `lola.py`.
- Re-run of `probe_p7_red.py` → `GATE OK`, `RED gaps proven: 0`, exit 0
  (same device L5 cool vs L7 hot; all 4 profiles load; smoke passed with
  hardware_touched=False).

## Real-scale note

The four JSON profiles are the simulation set the thread prescribes; routing
is a pure decision function over injected data (no parser/index/codec), so
the scenario battery + determinism check is the appropriate validation.
Real-hardware `DeviceProfiler` probe integration is the next step, not part
of this slice (the thread: "verify routing before touching real hardware").

## Deferred (P7 remainder, recorded)

Real `DeviceProfiler` (sensor reads), `RuntimeMonitor` loop (periodic state
refresh + re-route), per-scope `ExecutionEstimator` latency/energy models,
and wiring the router into `lola_runtime_loop` / the MINIMA scheduler.

Merge/close is Fatah's call. Stacked on #122 (P6) which is stacked on #121
(P0–P5); the module depends only on stdlib + fixture JSON, so it is
order-safe.
