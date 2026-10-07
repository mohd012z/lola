"""P7 — Adaptive Execution Fabric: device-adaptive routing of a capability gap.

Thread sections 5-7, 9:
  - a device profile is a CAPABILITY VECTOR with CPU / RAM / GPU / NPU /
    storage / thermal / battery / network kept INDEPENDENT — no single crude
    device score;
  - the SAME device under different DYNAMIC state (thermal throttling +
    low battery vs cool + charging) receives DIFFERENT execution policies;
  - routing is a hard hierarchy L0..L4 (deterministic -> lightweight ->
    local neural -> trusted edge -> cloud) with a RESTRICTED_LOCAL policy
    that blocks L3/L4;
  - the router asks "which available agent closes THIS gap most
    efficiently" — not "which is the biggest model" (smallest capability
    wins, mirroring lola_cognition_ladder / lola_model_tiers /
    lola_capability_envelope).

Composes (does not duplicate) the existing primitives:
  lola_cognition_ladder.smallest_capability  — picks the L-level for the gap
  lola_capability_envelope                   — the reachable-level surface
                                               for a runtime profile

Adds the dimensions the ladder/envelope cannot express: device capability
vector, dynamic state (battery/thermal/network), a RESTRICTED_LOCAL policy
boundary, and an agent registry with per-gap efficiency cost.

Deterministic: `now` and all device state are injected; no wall clock, no
hardware probe, no model calls, no network. Defaults deny (an unavailable or
unregistered route is refused, never silently picked).
"""
from __future__ import annotations
from dataclasses import dataclass, field
from typing import Mapping
import json
from pathlib import Path


# --- Device capability vector (section 5) --------------------------------
@dataclass(frozen=True)
class DeviceVector:
    """Independent capability axes — deliberately NOT collapsed to one score."""
    cpu_cores: int
    ram_mb: int
    gpu: bool = False
    npu: bool = False
    storage_free_mb: int = 0
    supports_local_gguf: bool = False
    trusted_edge_reachable: bool = False
    network: bool = False

    def __post_init__(self) -> None:
        if self.cpu_cores < 0 or self.ram_mb < 0 or self.storage_free_mb < 0:
            raise ValueError("device vector axes must be non-negative")


# --- Dynamic state (section 6) -------------------------------------------
@dataclass(frozen=True)
class RuntimeState:
    """Point-in-time device conditions that change the policy, not the device."""
    battery_percent: int = 100      # 0..100
    charging: bool = False
    thermal_throttling: bool = False
    available_ram_mb: int = 0
    network_available: bool = True

    def __post_init__(self) -> None:
        if not 0 <= self.battery_percent <= 100:
            raise ValueError("battery_percent must be 0..100")


# --- Policy ---------------------------------------------------------------
@dataclass(frozen=True)
class ExecutionPolicy:
    """Hard routing hierarchy + restrictions (section 7)."""
    restricted_local: bool = False   # blocks L3 (edge) / L4 (cloud)
    require_charging_for_local_neural: bool = False
    min_battery_for_local_neural: int = 20
    # ladder levels that are permitted regardless of the gap (allow-list of the
    # deterministic/local floor is always L0-L2); L5/L6 are local-neural.
    allowed_levels: frozenset[str] = field(
        default_factory=lambda: frozenset({"L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8"}))

    def permits(self, level: str) -> bool:
        if level not in self.allowed_levels:
            return False
        if self.restricted_local and level in ("L3", "L4", "L7"):
            return False
        return True


# --- Agent registry (section 9) ------------------------------------------
@dataclass(frozen=True)
class AgentCapability:
    id: str
    location: str                     # device | edge | cloud
    ladder_level: str                 # which L-level this agent closes
    capabilities: tuple[str, ...]
    cost_rank: int = 0                # strictly increasing with capability
    privacy_class: str = "local"
    trust_class: str = "trusted"
    status: str = "AVAILABLE"

    def can_close(self, required_capability: str) -> bool:
        return (self.status == "AVAILABLE"
                and required_capability in self.capabilities)


@dataclass(frozen=True)
class RoutingDecision:
    level: str | None
    agent_id: str | None
    reasons: tuple[str, ...]
    blocked_levels: tuple[str, ...]
    escalation: str                   # STOP | ESCALATE | HUMAN | NO_AGENT
    neural_involved: bool
    network_required: bool


def _device_can_run_local_neural(vec: DeviceVector, state: RuntimeState,
                                 policy: ExecutionPolicy) -> tuple[bool, str]:
    if not vec.supports_local_gguf:
        return False, "NO_LOCAL_GGUF"
    if state.thermal_throttling:
        return False, "THERMAL_THROTTLING"
    if state.available_ram_mb < 256:
        return False, "LOW_AVAILABLE_RAM"
    if not state.charging and state.battery_percent < policy.min_battery_for_local_neural:
        return False, "LOW_BATTERY"
    if policy.require_charging_for_local_neural and not state.charging:
        return False, "NOT_CHARGING"
    return True, ""


def route_gap(*,
              required_capability: str,
              vector: DeviceVector,
              state: RuntimeState,
              policy: ExecutionPolicy,
              agents: tuple[AgentCapability, ...]) -> RoutingDecision:
    """Choose the most efficient agent that closes `required_capability`.

    Order: deterministic floor (L0-L2) first; then local neural (L5/L6) only
    if the device can actually run it under current dynamic state; then
    trusted edge (L3); then cloud (L4/L7) — each gated by policy.permit and by
    the capability vector (edge needs trusted_edge_reachable, cloud needs
    network). If the smallest permitted level that has an AVAILABLE agent with
    the capability wins. No agent at the level -> escalate down the chain; if
    none can close it -> HUMAN (L8) if permitted, else NO_AGENT.
    """
    blocked: list[str] = []
    # policy-blocked levels are recorded up front, even if an earlier level wins
    for level in ("L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8"):
        if not policy.permits(level):
            blocked.append(f"{level}:POLICY" + ("_RESTRICTED_LOCAL" if policy.restricted_local else ""))
    order = ["L0", "L1", "L2", "L5", "L6", "L3", "L4", "L7", "L8"]

    for level in order:
        if not policy.permits(level):
            continue
        # hardware feasibility for this level
        if level in ("L5", "L6"):
            ok, why = _device_can_run_local_neural(vector, state, policy)
            if not ok:
                blocked.append(f"{level}:{why}")
                continue
        if level in ("L3",):
            if not vector.trusted_edge_reachable:
                blocked.append("L3:NO_EDGE")
                continue
        if level in ("L4", "L7"):
            if not vector.network or not state.network_available:
                blocked.append(f"{level}:NO_NETWORK")
                continue

        # cheapest AVAILABLE agent at this level with the capability
        candidates = [a for a in agents
                      if a.ladder_level == level and a.can_close(required_capability)]
        if not candidates:
            # level feasible but no agent registered -> skip (not blocked:
            # a different level may still have one)
            continue
        cheapest = min(candidates, key=lambda a: a.cost_rank)
        neural = level in ("L5", "L6", "L7")
        # the trusted edge (L3) is a private local link, not the public network;
        # only cloud (L4/L7) truly requires the network.
        network = level in ("L4", "L7")
        return RoutingDecision(level, cheapest.id,
                               ("cheapest_agent_at_level",),
                               tuple(blocked), "STOP",
                               neural, network)

    # nothing in the permitted chain closed it
    if policy.permits("L8"):
        return RoutingDecision("L8", None, ("all_capability_levels_unavailable",),
                               tuple(blocked), "HUMAN", False, False)
    return RoutingDecision(None, None, ("no_permitted_level_closes_gap",),
                           tuple(blocked), "NO_AGENT", False, False)


# --- Simulation profiles (section 17: verify routing before real hardware) -
# The four device profiles live in fixtures/adaptive_execution/*.json — the
# static simulation set the thread names (weak_phone / mid_phone / high_phone
# / home_server). Loaded relative to this file so the smoke is CWD-independent.
_PROFILE_DIR = Path(__file__).resolve().parent / "fixtures" / "adaptive_execution"


def _available_profiles() -> tuple[str, ...]:
    return tuple(sorted(p.stem for p in _PROFILE_DIR.glob("*.json")))


def load_profile(name: str) -> dict:
    path = _PROFILE_DIR / f"{name}.json"
    if not path.is_file():
        raise KeyError(f"unknown simulation profile: {name}; have {_available_profiles()}")
    prof = json.loads(path.read_text(encoding="utf-8"))
    for key in ("vector", "state", "agents"):
        if key not in prof:
            raise ValueError(f"profile {name} missing {key!r}")
    return prof


def simulate_profile(name: str, required_capability: str,
                     policy: ExecutionPolicy | None = None,
                     state: RuntimeState | None = None) -> RoutingDecision:
    prof = load_profile(name)
    vec = DeviceVector(**prof["vector"])
    st = state or RuntimeState(**prof["state"])
    pol = policy or ExecutionPolicy()
    agents = tuple(AgentCapability(**a) for a in prof["agents"])
    return route_gap(required_capability=required_capability, vector=vec,
                     state=st, policy=pol, agents=agents)


def run_adaptive_smoke() -> dict:
    """Scenario battery: routing is verified on SIMULATION before real hardware."""
    P = ExecutionPolicy()
    restricted = ExecutionPolicy(restricted_local=True)

    # 1. weak phone, deterministic gap -> local L0, no neural, no network
    w_det = simulate_profile("weak_phone", "cognition.deterministic", P)
    s1 = w_det.level == "L0" and w_det.agent_id == "local_deterministic" \
        and not w_det.neural_involved and not w_det.network_required and w_det.escalation == "STOP"

    # 2. weak phone, neural gap but NO local gguf -> must escalate to cloud L7
    w_neur = simulate_profile("weak_phone", "cognition.neural", P)
    s2 = w_neur.level == "L7" and w_neur.agent_id == "cloud_frontend" \
        and w_neur.network_required and "L5:NO_LOCAL_GGUF" in w_neur.blocked_levels

    # 3. mid phone, neural gap, cool + battery OK -> local L5, NOT cloud
    m_neur = simulate_profile("mid_phone", "cognition.neural", P)
    s3 = m_neur.level == "L5" and m_neur.agent_id == "local_tiny_gguf" \
        and not m_neur.network_required

    # 4. SAME mid phone but THERMAL THROTTLING + low battery -> local neural blocked,
    #    policy changes to cloud (dynamic state changes the policy, not the device)
    hot = RuntimeState(battery_percent=15, charging=False, thermal_throttling=True,
                       available_ram_mb=2000, network_available=True)
    m_hot = simulate_profile("mid_phone", "cognition.neural", P, state=hot)
    s4 = m_hot.level == "L7" and "L5:THERMAL_THROTTLING" in m_hot.blocked_levels \
        and m_hot.network_required

    # 5. high phone, neural gap, edge reachable -> edge L3 beats cloud (cheaper),
    #    but local L5 (cheaper still) wins if available -> smallest capability
    h_neur = simulate_profile("high_phone", "cognition.neural", P)
    s5 = h_neur.level == "L5" and h_neur.agent_id == "local_tiny_gguf"

    # 6. RESTRICTED_LOCAL blocks L3/L7: high phone restricted -> local L5 stays
    h_restr = simulate_profile("high_phone", "cognition.neural", restricted)
    s6 = h_restr.level == "L5" and h_restr.agent_id == "local_tiny_gguf" \
        and any(x.startswith("L3") for x in h_restr.blocked_levels) \
        and any(x.startswith("L7") for x in h_restr.blocked_levels)

    # 7. home server, neural gap -> server L6 (local) beats cloud L7
    hs_neur = simulate_profile("home_server", "cognition.neural", P)
    s7 = hs_neur.level == "L6" and hs_neur.agent_id == "server_large_gguf"

    # 8. gap no agent can close -> HUMAN if permitted, else NO_AGENT
    noagent = simulate_profile("weak_phone", "cognition.unavailable", P)
    s8 = noagent.escalation == "HUMAN" and noagent.level == "L8"
    noagent_restr = simulate_profile("weak_phone", "cognition.unavailable",
                                     ExecutionPolicy(restricted_local=True,
                                                     allowed_levels=frozenset({"L0", "L1", "L2"})))
    s8b = noagent_restr.escalation == "NO_AGENT" and noagent_restr.level is None

    # 9. determinism: same input -> identical decision
    d1 = simulate_profile("mid_phone", "cognition.neural", P)
    d2 = simulate_profile("mid_phone", "cognition.neural", P)
    s9 = d1 == d2

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8, s8b, s9])
    return {
        "passed": passed,
        "mode": "P7-ADAPTIVE-EXECUTION",
        "scenarios": {
            "weak_deterministic_local": s1,
            "weak_neural_escalates_cloud": s2,
            "mid_neural_local": s3,
            "mid_hot_battery_changes_policy": s4,
            "high_smallest_capability_wins": s5,
            "restricted_local_blocks_edge_cloud": s6,
            "home_server_local_wins": s7,
            "unavailable_gap_human": s8,
            "unavailable_gap_no_agent": s8b,
            "deterministic": s9,
        },
        "profiles": _available_profiles(),
        "neural_calls": 0,
        "external_calls": 0,
        "network_required": False,
        "hardware_touched": False,
    }


def profiles_json() -> str:
    profiles = {n: load_profile(n) for n in _available_profiles()}
    return json.dumps(profiles, indent=2, sort_keys=True, ensure_ascii=False)


if __name__ == "__main__":
    print(json.dumps(run_adaptive_smoke(), indent=2, sort_keys=True))
