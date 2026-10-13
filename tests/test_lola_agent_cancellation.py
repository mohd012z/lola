import threading
import unittest

from lola_agent_orchestrator import AgentOrchestrator, AgentStep
from lola_session_store import SessionStore
from lola_tool_registry import ToolRegistry, ToolSpec


class AgentCancellationTests(unittest.TestCase):
    def test_cancel_before_first_step(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            called = []
            registry.register(ToolSpec("run", lambda args: called.append(1)))
            cancel = threading.Event()
            cancel.set()
            result = AgentOrchestrator(registry, store).execute("s", [AgentStep("run", {})], cancel=cancel)
            self.assertEqual(called, [])
            self.assertEqual(result.error, "Cancelled")
            self.assertEqual([event.kind for event in result.events], ["agent.cancelled"])

    def test_cancel_between_steps(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            cancel = threading.Event()
            calls = []
            def first(args):
                calls.append("first")
                cancel.set()
                return 1
            registry.register(ToolSpec("first", first))
            registry.register(ToolSpec("second", lambda args: calls.append("second")))
            result = AgentOrchestrator(registry, store).execute(
                "s", [AgentStep("first", {}), AgentStep("second", {})], cancel=cancel
            )
            self.assertEqual(calls, ["first"])
            self.assertEqual(result.completed, 1)
            self.assertEqual(result.events[-1].kind, "agent.cancelled")

    def test_cancel_without_steps(self):
        with SessionStore() as store:
            cancel = threading.Event()
            cancel.set()
            result = AgentOrchestrator(ToolRegistry(), store).execute("s", [], cancel=cancel)
            self.assertEqual(result.error, "Cancelled")


if __name__ == "__main__":
    unittest.main()
