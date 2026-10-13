import unittest
from lola_tool_registry import ToolNotFound, ToolPermissionDenied, ToolRegistry, ToolSpec


class ToolRegistryTests(unittest.TestCase):
    def test_registered_tool_executes_with_permission(self):
        registry = ToolRegistry()
        registry.register(ToolSpec("echo", lambda args: args["text"], frozenset({"read"})))
        self.assertEqual(registry.execute("echo", {"text": "ok"}, permissions=frozenset({"read"})), "ok")

    def test_missing_permission_blocks_handler(self):
        calls = []
        registry = ToolRegistry()
        registry.register(ToolSpec("write", lambda args: calls.append(args), frozenset({"write"})))
        with self.assertRaises(ToolPermissionDenied):
            registry.execute("write", {"path": "x"})
        self.assertEqual(calls, [])

    def test_unknown_tool_rejected(self):
        with self.assertRaises(ToolNotFound):
            ToolRegistry().execute("missing", {})

    def test_duplicate_rejected(self):
        registry = ToolRegistry()
        spec = ToolSpec("echo", lambda args: args)
        registry.register(spec)
        with self.assertRaises(ValueError):
            registry.register(spec)

    def test_invalid_input_rejected(self):
        with self.assertRaises(ValueError):
            ToolSpec("../bad", lambda args: args)
        with self.assertRaises(TypeError):
            ToolSpec("bad", None)
        registry = ToolRegistry()
        registry.register(ToolSpec("echo", lambda args: args))
        with self.assertRaises(TypeError):
            registry.execute("echo", None)


if __name__ == "__main__":
    unittest.main()
