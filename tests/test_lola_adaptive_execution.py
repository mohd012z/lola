import unittest
from lola_adaptive_execution import (
    AgentCapability, DeviceVector, ExecutionPolicy, RuntimeState,
    route_gap, simulate_profile, run_adaptive_smoke)

P = ExecutionPolicy()
RESTRICTED = ExecutionPolicy(restricted_local=True)


def vec(**kw):
    d = dict(cpu_cores=8, ram_mb=8192, supports_local_gguf=True,
             trusted_edge_reachable=True, network=True, storage_free_mb=4096)
    d.update(kw)
    return DeviceVector(**d)


def state(**kw):
    d = dict(battery_percent=90, charging=False, thermal_throttling=False,
             available_ram_mb=3000, network_available=True)
    d.update(kw)
    return RuntimeState(**d)


AGENTS = (
    AgentCapability("det", "device", "L0", ("cognition.deterministic",), 0),
    AgentCapability("tiny", "device", "L5", ("cognition.neural",), 5),
    AgentCapability("edge", "edge", "L3", ("cognition.neural",), 3),
    AgentCapability("cloud", "cloud", "L7", ("cognition.neural",), 9),
)


class AdaptiveRoutingTests(unittest.TestCase):
    def test_deterministic_floor_wins(self):
        r = route_gap(required_capability="cognition.deterministic",
                      vector=vec(), state=state(), policy=P, agents=AGENTS)
        self.assertEqual(r.level, "L0")
        self.assertEqual(r.agent_id, "det")
        self.assertFalse(r.neural_involved)
        self.assertFalse(r.network_required)
        self.assertEqual(r.escalation, "STOP")

    def test_neural_gap_uses_local_when_device_can(self):
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(), state=state(), policy=P, agents=AGENTS)
        self.assertEqual(r.level, "L5")
        self.assertEqual(r.agent_id, "tiny")
        self.assertFalse(r.network_required)

    def test_local_neural_blocked_by_thermal(self):
        # edge (reachable, cheaper than cloud) wins when L5 is blocked by thermal
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(), state=state(thermal_throttling=True),
                      policy=P, agents=AGENTS)
        self.assertEqual(r.level, "L3")
        self.assertEqual(r.agent_id, "edge")
        self.assertIn("L5:THERMAL_THROTTLING", r.blocked_levels)
        self.assertFalse(r.network_required)

    def test_local_neural_blocked_by_low_battery(self):
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(), state=state(battery_percent=10, charging=False,
                                                available_ram_mb=2000),
                      policy=P, agents=AGENTS)
        self.assertNotEqual(r.level, "L5")
        self.assertIn("L5:LOW_BATTERY", r.blocked_levels)

    def test_no_local_gguf_no_edge_escalates_to_cloud(self):
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(supports_local_gguf=False, trusted_edge_reachable=False),
                      state=state(), policy=P, agents=AGENTS)
        self.assertIn("L5:NO_LOCAL_GGUF", r.blocked_levels)
        self.assertEqual(r.level, "L7")
        self.assertTrue(r.network_required)

    def test_restricted_local_blocks_edge_and_cloud(self):
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(supports_local_gguf=False), state=state(),
                      policy=RESTRICTED, agents=AGENTS)
        self.assertTrue(any(x.startswith("L3:POLICY") for x in r.blocked_levels))
        self.assertTrue(any(x.startswith("L7:POLICY") for x in r.blocked_levels))

    def test_restricted_local_with_no_local_gguf_and_no_edge_is_no_agent(self):
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(supports_local_gguf=False, trusted_edge_reachable=False),
                      state=state(),
                      policy=ExecutionPolicy(restricted_local=True,
                                             allowed_levels=frozenset({"L0", "L1", "L2"})),
                      agents=AGENTS)
        self.assertEqual(r.escalation, "NO_AGENT")
        self.assertIsNone(r.level)

    def test_cheapest_agent_at_level_wins(self):
        a = (AgentCapability("cloud_a", "cloud", "L7", ("cognition.neural",), 9),
             AgentCapability("cloud_b", "cloud", "L7", ("cognition.neural",), 4))
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(supports_local_gguf=False, trusted_edge_reachable=False),
                      state=state(), policy=P, agents=a)
        self.assertEqual(r.agent_id, "cloud_b")

    def test_unavailable_agent_is_skipped(self):
        a = (AgentCapability("tiny_down", "device", "L5", ("cognition.neural",), 5,
                             status="UNAVAILABLE"),
             AgentCapability("cloud", "cloud", "L7", ("cognition.neural",), 9))
        r = route_gap(required_capability="cognition.neural",
                      vector=vec(), state=state(), policy=P, agents=a)
        self.assertEqual(r.level, "L7")

    def test_gap_no_agent_closes_is_human(self):
        r = route_gap(required_capability="cognition.unavailable",
                      vector=vec(), state=state(), policy=P, agents=AGENTS)
        self.assertEqual(r.level, "L8")
        self.assertEqual(r.escalation, "HUMAN")

    def test_human_not_permitted_is_no_agent(self):
        r = route_gap(required_capability="cognition.unavailable",
                      vector=vec(), state=state(),
                      policy=ExecutionPolicy(allowed_levels=frozenset({"L0", "L1", "L2"})),
                      agents=AGENTS)
        self.assertIsNone(r.level)
        self.assertEqual(r.escalation, "NO_AGENT")

    def test_dynamic_state_changes_policy_for_same_device(self):
        cool = route_gap(required_capability="cognition.neural", vector=vec(),
                         state=state(battery_percent=90, thermal_throttling=False),
                         policy=P, agents=AGENTS)
        hot = route_gap(required_capability="cognition.neural", vector=vec(),
                        state=state(battery_percent=15, thermal_throttling=True),
                        policy=P, agents=AGENTS)
        self.assertEqual(cool.level, "L5")
        self.assertNotEqual(hot.level, "L5")

    def test_determinism(self):
        a = route_gap(required_capability="cognition.neural", vector=vec(),
                      state=state(), policy=P, agents=AGENTS)
        b = route_gap(required_capability="cognition.neural", vector=vec(),
                      state=state(), policy=P, agents=AGENTS)
        self.assertEqual(a, b)

    def test_battery_range_validation(self):
        with self.assertRaises(ValueError):
            RuntimeState(battery_percent=101)

    def test_vector_validation(self):
        with self.assertRaises(ValueError):
            DeviceVector(cpu_cores=-1, ram_mb=0)

    def test_simulation_scenarios(self):
        for prof in ("weak_phone", "mid_phone", "high_phone", "home_server"):
            r = simulate_profile(prof, "cognition.deterministic")
            self.assertEqual(r.level, "L0", prof)

    def test_smoke_battery_passes(self):
        r = run_adaptive_smoke()
        self.assertTrue(r["passed"])
        self.assertTrue(all(r["scenarios"].values()))
        self.assertFalse(r["hardware_touched"])
        self.assertEqual(r["neural_calls"], 0)
        self.assertEqual(r["external_calls"], 0)
        self.assertFalse(r["network_required"])


if __name__ == "__main__":
    unittest.main()
