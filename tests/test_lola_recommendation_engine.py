import unittest

from lola_conversation_state import ConversationState, TaskStage
from lola_followup_engine import generate_followups
from lola_recommendation_engine import (
    RecommendationCandidate,
    derive_runtime_candidates,
    recommend,
    run_recommendation_smoke,
)
from lola_runtime_loop import run_loop


class RecommendationEngineTests(unittest.TestCase):
    def setUp(self):
        self.state = ConversationState(active_task="follow-up engine", stage=TaskStage.VALIDATE)
        self.report = run_loop("implement follow-up engine")
        self.followups = generate_followups(self.state, self.report)

    def test_rejects_active_task_as_recommendation(self):
        c = RecommendationCandidate(
            "same", "Continue follow-up engine", "follow-up engine", "TEST", "RISK",
            task_relevance=5, risk_reduction=5,
        )
        self.assertEqual(recommend(self.state, self.report, (c,), followups=self.followups), ())

    def test_threshold_rejects_noise(self):
        c = RecommendationCandidate(
            "noise", "Explore unrelated item", "unrelated", "EXPLORE", "OPPORTUNITY",
            information_gain=1, distraction_cost=3,
        )
        self.assertEqual(recommend(self.state, self.report, (c,)), ())

    def test_high_value_adjacent_dependency_survives(self):
        c = RecommendationCandidate(
            "ui", "Validate UI contract", "chat UI contract", "VALIDATE", "DEPENDENCY",
            task_relevance=2, information_gain=2, risk_reduction=2, dependency_importance=3,
        )
        out = recommend(self.state, self.report, (c,))
        self.assertEqual(out[0].recommendation_id, "ui")

    def test_duplicate_followup_is_rejected(self):
        a = self.followups[0]
        c = RecommendationCandidate(
            "dup", a.label, a.subject, a.intent, "RISK",
            task_relevance=5, risk_reduction=5,
        )
        self.assertEqual(recommend(self.state, self.report, (c,), followups=self.followups), ())

    def test_validated_task_derives_regression_check(self):
        out = derive_runtime_candidates(self.state, self.report)
        self.assertTrue(any(x.candidate_id == "regression-check" for x in out))

    def test_score_penalizes_distraction(self):
        focused = RecommendationCandidate(
            "a", "A", "dep-a", "TEST", "DEPENDENCY",
            task_relevance=2, information_gain=2, risk_reduction=2, dependency_importance=2,
        )
        distracted = RecommendationCandidate(
            "b", "B", "dep-b", "TEST", "DEPENDENCY",
            task_relevance=2, information_gain=2, risk_reduction=2, dependency_importance=2,
            distraction_cost=4, context_switch_cost=2,
        )
        self.assertGreater(focused.score, distracted.score)

    def test_smoke(self):
        result = run_recommendation_smoke()
        self.assertTrue(result["passed"], result["checks"])


if __name__ == "__main__":
    unittest.main()
