"""P0-P3 integration regression: cognitive spine, governed tools, persistence and cancellation."""
import tempfile
import threading
import unittest
from pathlib import Path

from lola_agent_orchestrator import AgentOrchestrator, AgentStep
from lola_conversation_runtime import run_conversation_runtime_smoke
from lola_runtime_events import event_from_dict
from lola_session_store import SessionStore
from lola_tool_registry import ToolRegistry, ToolSpec


class IntegratedRuntimeTests(unittest.TestCase):
    def test_cognitive_spine_regression(self):
        report = run_conversation_runtime_smoke()
        self.assertTrue(report["passed"], report["checks"])
        self.assertEqual(report["external_model_calls"], 0)

    def test_tool_execution_persists_events_across_restart(self):
        with tempfile.TemporaryDirectory() as folder:
            database = Path(folder) / "lola.sqlite"
            registry = ToolRegistry()
            registry.register(ToolSpec("echo", lambda args: args["text"], frozenset({"read"})))
            with SessionStore(database) as store:
                result = AgentOrchestrator(registry, store).execute(
                    "s", [AgentStep("echo", {"text": "verified"})],
                    permissions=frozenset({"read"}),
                )
                self.assertEqual(result.results, ("verified",))
                self.assertEqual([e.kind for e in result.events], [
                    "tool.started", "tool.completed", "agent.completed",
                ])
            with SessionStore(database) as store:
                events = [e for e in store.history("s") if e.provenance == "runtime:event"]
                self.assertEqual([event_from_dict(e.metadata).kind for e in events], [
                    "tool.started", "tool.completed", "agent.completed",
                ])

    def test_permission_denial_does_not_execute_followup(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            calls = []
            registry.register(ToolSpec("write", lambda args: calls.append("write"), frozenset({"write"})))
            registry.register(ToolSpec("followup", lambda args: calls.append("followup")))
            result = AgentOrchestrator(registry, store).execute(
                "s", [AgentStep("write", {}), AgentStep("followup", {})]
            )
            self.assertEqual(calls, [])
            self.assertEqual(result.error, "ToolPermissionDenied")
            self.assertEqual(result.events[-1].kind, "agent.failed")

    def test_cancellation_prevents_followup_dispatch(self):
        with SessionStore() as store:
            registry = ToolRegistry()
            cancellation = threading.Event()
            calls = []
            def first(args):
                calls.append("first")
                cancellation.set()
            registry.register(ToolSpec("first", first))
            registry.register(ToolSpec("second", lambda args: calls.append("second")))
            result = AgentOrchestrator(registry, store).execute(
                "s", [AgentStep("first", {}), AgentStep("second", {})], cancel=cancellation
            )
            self.assertEqual(calls, ["first"])
            self.assertEqual(result.error, "Cancelled")
            self.assertEqual(result.events[-1].kind, "agent.cancelled")


if __name__ == "__main__":
    unittest.main()
