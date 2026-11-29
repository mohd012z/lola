import unittest
from lola_on_demand_agents import AgentId, TaskRequest
from lola_specialist_inference import ROLE_INSTRUCTIONS, make_specialist_swarm, agent_catalog


class SpecialistInferenceTests(unittest.TestCase):
    def test_all_twelve_roles_have_instructions(self):
        self.assertEqual(set(ROLE_INSTRUCTIONS), set(AgentId))
        self.assertEqual(len(agent_catalog()), 12)

    def test_lazy_activation_and_correct_role(self):
        calls = []
        def infer(role, prompt):
            calls.append((role, prompt))
            return "evidence pending"
        swarm = make_specialist_swarm(infer)
        self.assertEqual(calls, [])
        result = swarm.dispatch(TaskRequest(AgentId.ANDROID, "review APK", True))
        self.assertEqual(result.status, "completed")
        self.assertEqual(calls, [(ROLE_INSTRUCTIONS[AgentId.ANDROID], "review APK")])

    def test_each_role_is_distinct(self):
        seen = []
        swarm = make_specialist_swarm(lambda role, prompt: seen.append(role) or "ok")
        for agent in AgentId:
            self.assertEqual(swarm.dispatch(TaskRequest(agent, "inspect", True)).status, "completed")
        self.assertEqual(len(set(seen)), 12)

    def test_unapproved_request_does_not_call_model(self):
        calls = []
        swarm = make_specialist_swarm(lambda role, prompt: calls.append(1) or "ok")
        with self.assertRaises(PermissionError):
            swarm.dispatch(TaskRequest(AgentId.RESEARCH, "query"))
        self.assertFalse(calls)

    def test_blank_provider_response_fails_closed(self):
        swarm = make_specialist_swarm(lambda role, prompt: " ")
        result = swarm.dispatch(TaskRequest(AgentId.TESTER, "check", True))
        self.assertEqual(result.status, "failed")

    def test_adapter_required(self):
        with self.assertRaises(TypeError):
            make_specialist_swarm(None)


if __name__ == "__main__":
    unittest.main()
