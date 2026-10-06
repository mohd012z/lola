import unittest

from lola_conversation_runtime import run_conversation
from lola_conversation_state import ConversationState, TaskStage
from lola_recommendation_engine import RecommendationCandidate
from lola_response_envelope import build_response, run_response_envelope_smoke


class ProgressiveResponseTests(unittest.TestCase):
    def setUp(self):
        self.state = ConversationState(
            project="lola",
            focus="chat",
            active_task="response envelope",
            stage=TaskStage.IMPLEMENT,
            unresolved=("renderer",),
        )
        self.runtime = run_conversation("implement response envelope", self.state)

    def test_canonical_schema_and_surface(self):
        packet = build_response(self.runtime, self.state).as_dict()
        self.assertEqual(packet["schema_version"], "lola.response.v1")
        self.assertIn("answer", packet["surface"])
        self.assertIn("followups", packet["surface"])
        self.assertIn("recommendations", packet["surface"])

    def test_diagnostics_are_progressively_disclosed(self):
        packet = build_response(self.runtime, self.state).as_dict()
        self.assertTrue(packet["disclosure"]["diagnostics_collapsed"])
        self.assertIn("evidence", packet["disclosure"])
        self.assertIn("safe_flow", packet["disclosure"])

    def test_evidence_matches_runtime(self):
        packet = build_response(self.runtime, self.state).as_dict()
        ev = packet["disclosure"]["evidence"]
        self.assertEqual(tuple(ev["evidence_ids"]), self.runtime.report.evidence_ids)
        self.assertEqual(ev["state"], self.runtime.report.confidence)

    def test_followups_keep_task_subject(self):
        packet = build_response(self.runtime, self.state).as_dict()
        self.assertTrue(any(x["subject"] == self.state.active_task for x in packet["surface"]["followups"]))

    def test_adjacent_recommendation_can_be_added(self):
        candidate = RecommendationCandidate(
            "renderer-check", "Validate renderer", "renderer contract", "VALIDATE", "DEPENDENCY",
            task_relevance=2, information_gain=2, risk_reduction=2, dependency_importance=3,
        )
        packet = build_response(
            self.runtime, self.state, recommendation_candidates=(candidate,)
        ).as_dict()
        self.assertTrue(any(x["id"] == "renderer-check" for x in packet["surface"]["recommendations"]))

    def test_no_hidden_reasoning_field(self):
        packet = build_response(self.runtime, self.state).as_dict()
        keys = str(packet).casefold()
        self.assertNotIn("chain_of_thought", keys)
        self.assertNotIn("hidden_reasoning", keys)

    def test_smoke(self):
        result = run_response_envelope_smoke()
        self.assertTrue(result["passed"], result["checks"])


if __name__ == "__main__":
    unittest.main()
