import unittest

from lola_on_demand_agents import AgentId, OnDemandSwarm, TaskRequest


class OnDemandSwarmTests(unittest.TestCase):
    def test_twelve_unique_agents(self):
        specs = OnDemandSwarm().list_agents()
        self.assertEqual(len(specs), 12)
        self.assertEqual(len({spec.agent for spec in specs}), 12)

    def test_no_implicit_execution(self):
        calls = []
        swarm = OnDemandSwarm({AgentId.RESEARCH: lambda p: calls.append(p) or "ok"})
        self.assertEqual(calls, [])
        with self.assertRaises(PermissionError):
            swarm.dispatch(TaskRequest(AgentId.RESEARCH, "test"))
        self.assertEqual(calls, [])

    def test_only_requested_handler_runs(self):
        calls = []
        swarm = OnDemandSwarm({
            AgentId.RESEARCH: lambda p: calls.append("research") or "done",
            AgentId.TESTER: lambda p: calls.append("tester") or "done",
        })
        result = swarm.dispatch(TaskRequest(AgentId.TESTER, "check", True))
        self.assertEqual(result.status, "completed")
        self.assertEqual(calls, ["tester"])

    def test_external_actions_denied(self):
        swarm = OnDemandSwarm({AgentId.BUILDER: lambda p: "built"})
        with self.assertRaises(PermissionError):
            swarm.dispatch(TaskRequest(AgentId.BUILDER, "build", True, True))

    def test_missing_handler_is_not_fake_success(self):
        result = OnDemandSwarm().dispatch(TaskRequest(AgentId.ANDROID, "build", True))
        self.assertEqual(result.status, "unavailable")

    def test_failure_does_not_leak_exception_message(self):
        def bad(_):
            raise ValueError("secret-token")
        result = OnDemandSwarm({AgentId.SECURITY: bad}).dispatch(
            TaskRequest(AgentId.SECURITY, "audit", True))
        self.assertEqual(result.status, "failed")
        self.assertNotIn("secret-token", result.output)

    def test_reentrant_execution_rejected(self):
        swarm = OnDemandSwarm()
        def nested(_):
            with self.assertRaises(RuntimeError):
                swarm.dispatch(TaskRequest(AgentId.TESTER, "nested", True))
            return "safe"
        swarm._handlers[AgentId.RESEARCH] = nested
        self.assertEqual(swarm.dispatch(TaskRequest(AgentId.RESEARCH, "outer", True)).status,
                         "completed")


if __name__ == "__main__":
    unittest.main()
