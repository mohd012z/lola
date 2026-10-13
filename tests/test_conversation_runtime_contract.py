"""Regression contract for LOLA's conversation-to-cognition integration.

Run from the repository root:
    python -m unittest discover -s tests -p 'test_conversation_runtime_contract.py' -v
"""
import unittest

from lola_conversation_runtime import run_conversation_runtime_smoke


class ConversationRuntimeContractTests(unittest.TestCase):
    def test_all_smoke_invariants(self):
        result = run_conversation_runtime_smoke()
        self.assertIsInstance(result, dict)
        checks = result["checks"]
        self.assertGreaterEqual(len(checks), 9)
        for name, passed in checks.items():
            with self.subTest(invariant=name):
                self.assertIs(passed, True)
        self.assertEqual(result["check_count"], len(checks))
        self.assertTrue(result["passed"])

    def test_smoke_requires_no_external_model(self):
        result = run_conversation_runtime_smoke()
        self.assertEqual(result["external_model_calls"], 0)


if __name__ == "__main__":
    unittest.main()
