import unittest

from lola_conversation_state import ConversationState, TaskStage
from lola_followup_engine import generate_followups, run_followup_smoke
from lola_runtime_loop import run_loop


class FollowUpEngineTests(unittest.TestCase):
    def test_implementation_stage_proposes_test(self):
        state = ConversationState(active_task="runtime adapter", stage=TaskStage.IMPLEMENT)
        actions = generate_followups(state, run_loop("implement runtime adapter"))
        self.assertTrue(any(a.intent == "TEST" for a in actions))

    def test_unverified_result_proposes_verification_first(self):
        state = ConversationState(active_task="runtime adapter", stage=TaskStage.DESIGN)
        actions = generate_followups(state, run_loop("implement runtime adapter"))
        self.assertEqual(actions[0].intent, "VERIFY")
        self.assertEqual(actions[0].priority, 0)

    def test_supported_troubleshooting_keeps_repair_path(self):
        state = ConversationState(active_task="build failure", stage=TaskStage.UNDERSTAND)
        report = run_loop("why does build fail", verified_state={"why does build fail": "dependency"})
        actions = generate_followups(state, report)
        self.assertTrue(any(a.intent == "REPAIR" for a in actions))

    def test_unresolved_item_becomes_concrete_action(self):
        state = ConversationState(
            active_task="chat",
            stage=TaskStage.DESIGN,
            unresolved=("progressive UI",),
        )
        actions = generate_followups(state, run_loop("design chat"), max_actions=8)
        item = next(a for a in actions if a.intent == "RESOLVE")
        self.assertEqual(item.subject, "progressive UI")

    def test_empty_state_does_not_invent_subject(self):
        report = run_loop("")
        self.assertEqual(generate_followups(ConversationState(), report), ())

    def test_actions_are_bounded(self):
        state = ConversationState(
            active_task="chat",
            stage=TaskStage.IMPLEMENT,
            unresolved=("a", "b", "c", "d"),
        )
        self.assertLessEqual(len(generate_followups(state, run_loop("implement chat"))), 4)

    def test_smoke(self):
        result = run_followup_smoke()
        self.assertTrue(result["passed"], result["checks"])


if __name__ == "__main__":
    unittest.main()
