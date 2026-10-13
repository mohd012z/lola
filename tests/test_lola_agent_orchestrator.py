import unittest

from lola_agent_orchestrator import AgentOrchestrator, AgentStep
from lola_session_store import SessionStore
from lola_tool_registry import ToolRegistry, ToolSpec


class AgentOrchestratorTests(unittest.TestCase):
    def test_ordered_execution_and_audit(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            registry.register(ToolSpec("double", lambda args: args["x"] * 2))
            runner = AgentOrchestrator(registry, store)
            result = runner.execute("session", [AgentStep("double", {"x": 2}), AgentStep("double", {"x": 4})])
            self.assertEqual(result.results, (4, 8))
            self.assertEqual(result.completed, 2)
            self.assertFalse(result.stopped)
            self.assertEqual(len(store.history("session")), 5)

    def test_denied_tool_stops_remaining_steps(self):
        with SessionStore() as store:
            called = []
            registry = ToolRegistry()
            registry.register(ToolSpec("restricted", lambda args: called.append("restricted"), frozenset({"write"})))
            registry.register(ToolSpec("next", lambda args: called.append("next")))
            result = AgentOrchestrator(registry, store).execute(
                "s", [AgentStep("restricted", {}), AgentStep("next", {})]
            )
            self.assertTrue(result.stopped)
            self.assertEqual(result.error, "ToolPermissionDenied")
            self.assertEqual(called, [])
            self.assertEqual([event.content for event in store.history("s")], ["tool.started", "tool.failed", "agent.failed"])

    def test_step_budget_enforced_before_execution(self):
        with SessionStore() as store:
            runner = AgentOrchestrator(ToolRegistry(), store, max_steps=1)
            with self.assertRaises(ValueError):
                runner.execute("s", [AgentStep("x", {}), AgentStep("y", {})])
            self.assertEqual(store.history("s"), ())

    def test_handler_error_is_recorded_without_leaking_details(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            def failing(args):
                raise RuntimeError("sensitive details")
            registry.register(ToolSpec("failing", failing))
            result = AgentOrchestrator(registry, store).execute("s", [AgentStep("failing", {})])
            self.assertEqual(result.error, "RuntimeError")
            self.assertNotIn("sensitive details", str(store.history("s")))


if __name__ == "__main__":
    unittest.main()
