import unittest

from lola_conversation_runtime import run_conversation, run_conversation_runtime_smoke
from lola_conversation_state import ConversationState


class ConversationRuntimeIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.state = ConversationState(
            project="lola",
            focus="chat",
            current_goal="coherent conversation",
            active_task="integrate state with cognition",
            last_answer_claim="the integration spine is missing",
            last_recommended_action="wire runtime adapter",
            confirmed_decisions=("reuse existing runtime",),
            unresolved=("answer refinery",),
        )

    def test_normal_question_preserved(self):
        result = run_conversation(
            "why does the build fail",
            self.state,
            verified_state={"why does the build fail": "missing dependency"},
        )
        self.assertEqual(result.report.question, "why does the build fail")
        self.assertEqual(result.report.answer_type, "TROUBLESHOOTING")

    def test_proceed_expands_explicit_state(self):
        result = run_conversation("proceed", self.state)
        self.assertEqual(result.context.request.intent, "CONTINUE")
        self.assertIn(self.state.active_task, result.report.question)
        self.assertIn(self.state.last_recommended_action, result.report.question)

    def test_recheck_expands_subject(self):
        result = run_conversation("recheck", self.state)
        self.assertEqual(result.context.request.intent, "RECHECK")
        self.assertTrue(result.report.question.startswith("recheck:"))
        self.assertIn(self.state.active_task, result.report.question)

    def test_missing_context_fails_closed(self):
        result = run_conversation("proceed", ConversationState())
        self.assertEqual(result.context.request.intent, "NEEDS_CONTEXT")
        self.assertEqual(result.report.external_sources_used, 0)

    def test_packet_exposes_context_and_runtime(self):
        result = run_conversation("recheck", self.state)
        packet = result.as_dict()
        self.assertEqual(packet["context"]["project"], "lola")
        self.assertIn("runtime", packet)
        self.assertIn("planned_sections", packet["runtime"])

    def test_smoke(self):
        result = run_conversation_runtime_smoke()
        self.assertTrue(result["passed"], result["checks"])
        self.assertEqual(result["external_model_calls"], 0)


if __name__ == "__main__":
    unittest.main()
