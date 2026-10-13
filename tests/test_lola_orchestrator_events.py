import unittest

from lola_agent_orchestrator import AgentOrchestrator, AgentStep
from lola_session_store import SessionStore
from lola_tool_registry import ToolRegistry, ToolSpec
from lola_runtime_events import event_from_dict


class OrchestratorEventIntegrationTests(unittest.TestCase):
    def test_success_events_are_ordered_and_durable(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            registry.register(ToolSpec("echo", lambda args: args["message"]))
            result = AgentOrchestrator(registry, store).execute(
                "s", [AgentStep("echo", {"message": "hello"})]
            )
            self.assertEqual(
                [event.kind for event in result.events],
                ["tool.started", "tool.completed", "agent.completed"],
            )
            saved = [event for event in store.history("s") if event.provenance == "runtime:event"]
            self.assertEqual(len(saved), 3)
            self.assertEqual(
                [event_from_dict(event.metadata).kind for event in saved],
                [event.kind for event in result.events],
            )

    def test_failure_does_not_leak_exception_message(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            def fail(args):
                raise RuntimeError("private credential")
            registry.register(ToolSpec("fail", fail))
            result = AgentOrchestrator(registry, store).execute("s", [AgentStep("fail", {})])
            self.assertEqual(
                [event.kind for event in result.events],
                ["tool.started", "tool.failed", "agent.failed"],
            )
            self.assertNotIn("private credential", str(result.events))
            self.assertNotIn("private credential", str(store.history("s")))


if __name__ == "__main__":
    unittest.main()
