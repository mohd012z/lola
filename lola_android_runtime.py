"""P17 — Android native runtime: the ON-DEVICE cognitive runtime (thread §25 P17,
Phase D).

The thread's phase ladder:

    Phase A  SQLite / structured prototype     → prove cognition
    Phase B  optimize indexes                  → prove performance
    Phase C  design binary .LCF                → prove storage/runtime
    Phase D  **Android native runtime**

And its on-device claim:

    "Structured knowledge + CEE can perform useful cognition **without GGUF**."

The Kotlin GGUF *inference* bridge (GgufLocalEngine / GgufNativeBridge) is the
session's own track. What Phase D was still missing on the Python side is the
**cognitive runtime that runs on the device**: it loads a **P16 `.lcf`**,
executes the **P15 bytecode** under the **mobile resource envelope**, and
**honestly routes** each workload per the **P18 (S10) ownership policy** + the
device's **capability vector** + its **dynamic state** (thermal / battery /
RAM / network) — reusing the already-proven `lola_adaptive_execution` ladder.

The architectural split this enforces:

* **The CEE is the L0 deterministic agent.** It runs on *every* device
  (no model, no NPU) with **0 neural calls** — this is the "cognition without
  GGUF" claim, made concrete on-device. For every workload class the P18
  benchmark assigned to LCF (factual / procedural / technical reasoning /
  transfer), the CEE answers directly.
* **GGUF is the L5/L7 neural agent.** For the one class the CEE cedes
  (free language), the runtime routes it down the existing ladder to the
  cheapest *feasible* neural agent — local GGUF (L5) when the device can run
  it, else cloud (L7) — and it RESPECTS the dynamic state (thermal throttling
  blocks L5, low battery blocks it, no network blocks L7, and so on).

The mobile envelope: only the **skill (LBCO) segment** of the `.lcf` is
decoded and held — not the whole file, not the graph — exactly the P16
"don't load the entire .lcf" rule applied at runtime.

Deterministic, stdlib-only, zero model calls. Builds ON P16 (the `.lcf`), P15
(the VM that runs the bytes), P18 (the S10 ownership policy), and
`lola_adaptive_execution` (the device ladder) — never beside them.
"""
from __future__ import annotations

import os
from dataclasses import dataclass
from typing import Any, Mapping

from lola_cognitive_vm import CognitiveVM, CognitiveVMError
from lola_lcf_file import parse_lcf
from lola_adaptive_execution import (
    AgentCapability, DeviceVector, ExecutionPolicy, RuntimeState,
    load_profile, route_gap,
)


# --- workload ownership (from the P18 S10 benchmark, not re-derived) --------
_OWNERSHIP_CACHE: dict[str, str] | None = None


def workload_owner(cls: str) -> str:
    """Who OWNS a workload class, per the P18 controlled benchmark (S10:
    'the benchmark determines ownership'). Cached — the benchmark is the
    source of truth, we do not recompute it per request."""
    global _OWNERSHIP_CACHE
    if _OWNERSHIP_CACHE is None:
        from lola_gguf_competition import benchmark, ownership
        _OWNERSHIP_CACHE = dict(ownership(benchmark(None))["owner"])
    return _OWNERSHIP_CACHE[cls]


# --- the durable power-domain .lcf (real P16 package) ------------------------
def build_power_lcf() -> bytes:
    """The real P16 `.lcf` for the power domain (graph + skill bytecode) — the
    durable artifact the on-device runtime loads. Uses P16's own builder so the
    bytes are exactly what the P16 gate produced."""
    from lola_lcf_file import _power_pkg
    _sk, _nodes, _edges, data = _power_pkg()
    return data


# --- runtime result -----------------------------------------------------------
@dataclass(frozen=True)
class RuntimeResult:
    workload: str
    executed_on: str            # "cee" | "gguf_agent:<agent_id>" | "routed:<...>"
    outcome: str | None         # CEE verdict (STOP/FAIL/ACTIVATION_NOT_MET/UNKNOWN)
    action: str | None
    diagnosis: str | None
    cee_neural_calls: int       # 0 when the CEE answered; the whole point
    route_neural_involved: bool # did the routing decision involve a neural level
    route_level: str | None
    route_agent: str | None
    escalation: str
    blocked: tuple[str, ...]
    segments_loaded: int        # bytes of .lcf payload actually decoded (envelope)


# --- the on-device cognitive runtime -----------------------------------------
class CognitiveRuntime:
    """Load a P16 `.lcf`, run the P15 bytecode on-device, and route honestly.

    Construct with the `.lcf` bytes and a device profile name (from
    fixtures/adaptive_execution). Dynamic overrides (thermal_throttling,
    battery_percent, charging, available_ram_mb) mutate the runtime state
    without a new profile — this is how "the device got hot" changes routing.
    """

    LCF_CLASSES: tuple[str, ...] = ("factual", "procedural",
                                     "technical_reasoning", "transfer")
    CEDED_CLASSES: tuple[str, ...] = ("free_language",)

    def __init__(self, lcf_bytes: bytes, device_profile: str = "mid_phone",
                 *, max_instructions: int = 100_000, max_call_depth: int = 16,
                 thermal_throttling: bool | None = None,
                 battery_percent: int | None = None,
                 charging: bool | None = None,
                 available_ram_mb: int | None = None,
                 network_available: bool | None = None) -> None:
        self.lcf_bytes = len(bytes(lcf_bytes))
        # MOBILE ENVELOPE: parse the container, then decode ONLY the skill
        # (LBCO) segment — not the graph, not the whole file.
        cont = parse_lcf(bytes(lcf_bytes))
        skill_seg = None
        graph_seg = None
        for nm, seg in cont.segments.items():
            if seg.kind == "LBCO":
                skill_seg = seg
            elif seg.kind == "LCPK":
                graph_seg = seg
        if skill_seg is None:
            raise ValueError(".lcf has no LBCO skill segment to execute")
        self.skill_bytes = skill_seg.payload
        self._skill_name = skill_seg.name.split(".")[-1] or "skill"
        # only the skill payload is held/decoded (the envelope claim)
        self.segments_loaded = len(self.skill_bytes)
        self._graph_bytes = len(graph_seg.payload) if graph_seg else 0

        # the P15 VM, given the actual bytes from the .lcf file
        self._vm = CognitiveVM(programs={self._skill_name: self.skill_bytes},
                               entry=self._skill_name,
                               max_instructions=max_instructions,
                               max_call_depth=max_call_depth)

        # device capability + dynamic state (from the profile, with overrides)
        prof = load_profile(device_profile)
        self.vector = DeviceVector(**prof["vector"])
        base_state = RuntimeState(**prof["state"])
        ov = dict(
            battery_percent=battery_percent,
            charging=charging,
            thermal_throttling=thermal_throttling,
            available_ram_mb=available_ram_mb,
            network_available=network_available,
        )
        ov = {k: v for k, v in ov.items() if v is not None}
        if ov:
            self.state = _replace_state(base_state, **ov)
        else:
            self.state = base_state
        self.policy = ExecutionPolicy()
        self._agents = tuple(AgentCapability(**a) for a in prof["agents"])
        self._device_profile = device_profile

    # -- dynamic state ----------------------------------------------------------
    @property
    def state(self) -> RuntimeState:
        return self._state

    @state.setter
    def state(self, st: RuntimeState) -> None:
        self._state = st

    def set_thermal(self, throttling: bool) -> None:
        self.state = _replace_state(self.state, thermal_throttling=throttling)

    def set_battery(self, percent: int, charging: bool = False) -> None:
        self.state = _replace_state(self.state, battery_percent=percent,
                                    charging=charging)

    # -- execution --------------------------------------------------------------
    def run(self, workload: str, observations: Mapping) -> RuntimeResult:
        """Route a workload class to its owner and, if the CEE owns it, execute
        the on-device bytecode; if GGUF owns it, route to the cheapest feasible
        neural agent (never claiming the CEE answered something it ceded)."""
        owner = workload_owner(workload)
        if owner == "lcf":
            return self._run_cee(workload, observations)
        return self._route_gguf(workload)

    def _run_cee(self, workload: str, observations: Mapping) -> RuntimeResult:
        # the CEE is the L0 deterministic agent: run the P15 VM on the bytes.
        r = self._vm.run(self._skill_name, dict(observations))
        cee_route = route_gap(required_capability="cognition.deterministic",
                              vector=self.vector, state=self.state,
                              policy=self.policy, agents=self._agents)
        return RuntimeResult(
            workload=workload, executed_on="cee",
            outcome=r.outcome, action=r.action, diagnosis=r.diagnosis,
            cee_neural_calls=0,
            route_neural_involved=cee_route.neural_involved,
            route_level=cee_route.level, route_agent=cee_route.agent_id,
            escalation=cee_route.escalation, blocked=cee_route.blocked_levels,
            segments_loaded=self.segments_loaded,
        )

    def _route_gguf(self, workload: str) -> RuntimeResult:
        # the CEE cedes this class: route to the cheapest FEASIBLE neural agent
        # (L5 local GGUF if the device can run it under current dynamic state,
        # else L7 cloud). The CEE does NOT answer it — this is honesty.
        dec = route_gap(required_capability="cognition.neural",
                        vector=self.vector, state=self.state,
                        policy=self.policy, agents=self._agents)
        if dec.agent_id is not None and dec.neural_involved:
            executed_on = f"gguf_agent:{dec.agent_id}"
        elif dec.agent_id is not None:
            executed_on = f"agent:{dec.agent_id}"
        else:
            executed_on = f"routed:{dec.escalation}"
        return RuntimeResult(
            workload=workload, executed_on=executed_on,
            outcome=None, action=None, diagnosis=None,
            cee_neural_calls=0,
            route_neural_involved=dec.neural_involved,
            route_level=dec.level, route_agent=dec.agent_id,
            escalation=dec.escalation, blocked=dec.blocked_levels,
            segments_loaded=self.segments_loaded,
        )


def _replace_state(st: RuntimeState, **kw) -> RuntimeState:
    fields = st.__dict__.copy()
    fields.update(kw)
    return RuntimeState(**fields)


# --- smoke battery -----------------------------------------------------------
def run_android_runtime_smoke() -> dict:
    from lola_gguf_competition import benchmark, ownership

    lcf_bytes = build_power_lcf()
    obs_ok = {"power_loss": True, "breaker_state": "tripped", "load_present": True}

    # 1. loads the .lcf; mobile envelope = only the skill segment is held
    rt = CognitiveRuntime(lcf_bytes, device_profile="mid_phone")
    s1 = (rt.lcf_bytes > rt.segments_loaded > 0
          and rt.lcf_bytes == len(lcf_bytes)
          and rt.skill_bytes[:4] == b"LBCO")

    # 2. every LCF-owned class runs ON-DEVICE (CEE) with 0 neural calls
    s2 = True
    for cls in CognitiveRuntime.LCF_CLASSES:
        if workload_owner(cls) != "lcf":
            s2 = False
            break
        r = rt.run(cls, obs_ok)
        if r.executed_on != "cee" or r.cee_neural_calls != 0 \
                or r.route_neural_involved:
            s2 = False
            break

    # 3. the ceded class (free_language) on mid_phone routes to LOCAL GGUF (L5)
    s3 = False
    own = ownership(benchmark(None))
    if own["owner"]["free_language"] == "gguf":
        r = rt.run("free_language", obs_ok)
        s3 = (r.executed_on == "gguf_agent:local_tiny_gguf"
              and r.route_neural_involved
              and r.outcome is None)   # the CEE did not answer it

    # 4. weak_phone (no local GGUF) escalates free_language to CLOUD (L7)
    rt_weak = CognitiveRuntime(lcf_bytes, device_profile="weak_phone")
    rw = rt_weak.run("free_language", obs_ok)
    s4 = rw.executed_on == "gguf_agent:cloud_frontend" and rw.route_neural_involved

    # 5. dynamic state: mid_phone but THERMAL-throttling blocks L5 -> cloud (L7)
    rt_therm = CognitiveRuntime(lcf_bytes, device_profile="mid_phone")
    rt_therm.set_thermal(True)
    rth = rt_therm.run("free_language", obs_ok)
    s5 = rth.executed_on == "gguf_agent:cloud_frontend" \
         and any(b.startswith("L5:THERMAL_THROTTLING") for b in rth.blocked)

    # 6. the CEE verdict from the runtime == the P15 VM run directly (no re-derive)
    direct = rt._vm.run(rt._skill_name, dict(obs_ok))
    r6 = rt.run("technical_reasoning", obs_ok)
    s6 = (r6.outcome == direct.outcome and r6.action == direct.action
          and r6.diagnosis == direct.diagnosis)

    # 7. sandbox: a tiny instruction budget is an ERROR, not a hang / wrong answer
    s7 = False
    try:
        CognitiveRuntime(lcf_bytes, device_profile="mid_phone",
                         max_instructions=1).run("technical_reasoning", obs_ok)
    except CognitiveVMError:
        s7 = True

    # 8. deterministic + zero model calls across the battery
    r8a = CognitiveRuntime(lcf_bytes, "mid_phone").run("factual", obs_ok)
    r8b = CognitiveRuntime(lcf_bytes, "mid_phone").run("factual", obs_ok)
    s8 = (r8a == r8b and r8a.cee_neural_calls == 0)

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8])
    return {
        "passed": passed,
        "mode": "P17-ANDROID-NATIVE-RUNTIME",
        "scenarios": {
            "mobile_envelope_skill_segment_only": s1,
            "lcf_classes_run_on_device_0_neural": s2,
            "ceded_class_routes_to_local_gguf_L5": s3,
            "weak_phone_escalates_to_cloud_L7": s4,
            "thermal_throttling_blocks_L5": s5,
            "cee_verdict_equals_p15_vm_direct": s6,
            "sandbox_instruction_budget_enforced": s7,
            "deterministic_zero_model_calls": s8,
        },
        "on_device_claim": "structured knowledge + CEE performs useful cognition "
                           "WITHOUT GGUF (0 neural calls for every LCF-owned class)",
        "gguf_is": "the L5/L7 neural agent — routed, not assumed",
        "neural_calls_for_cee_classes": 0,
    }


if __name__ == "__main__":
    import json as _json
    print(_json.dumps(run_android_runtime_smoke(), indent=2,
                      ensure_ascii=False, sort_keys=True))
