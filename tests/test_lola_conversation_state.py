import unittest

from lola_conversation_state import (
    ContextItem,
    ConversationState,
    MemoryCandidate,
    TaskStage,
    compile_context,
    memory_write_gate,
    resolve_request,
)


class ConversationStateTests(unittest.TestCase):
    def setUp(self):
        self.state = ConversationState(
            project="lola",
            focus="chat",
            current_goal="better chat",
            active_task="conversation P0",
            stage=TaskStage.DESIGN,
            last_answer_claim="context replay is noisy",
            last_recommended_action="implement state layer",
            history=(
                ContextItem("a", "verified decision", priority=0, verified=True, project="lola"),
                ContextItem("b", "verified decision", priority=1, project="lola"),
                ContextItem("c", "old", superseded=True, project="lola"),
                ContextItem("d", "wrong project", project="ceet"),
            ),
        )

    def test_proceed_uses_explicit_next_action(self):
        r = resolve_request("proceed", self.state)
        self.assertEqual(r.intent, "CONTINUE")
        self.assertEqual(r.action, "implement state layer")
        self.assertEqual(r.subject, "conversation P0")

    def test_why_uses_last_claim(self):
        self.assertEqual(resolve_request("why?", self.state).subject, "context replay is noisy")

    def test_missing_referent_is_not_invented(self):
        self.assertEqual(resolve_request("proceed", ConversationState()).intent, "NEEDS_CONTEXT")

    def test_refinery_filters_duplicate_superseded_cross_project(self):
        p = compile_context("recheck", self.state)
        self.assertEqual([x.item_id for x in p.selected], ["a"])
        self.assertEqual(p.filtered_count, 3)

    def test_memory_gate_is_conservative(self):
        self.assertFalse(memory_write_gate(
            MemoryCandidate("claim", "project", "fact", "chat", verified=False)
        ).save)
        self.assertTrue(memory_write_gate(
            MemoryCandidate("decision", "project", "decision", "chat", verified=True)
        ).save)
        self.assertFalse(memory_write_gate(
            MemoryCandidate("secret", "project", "note", "chat", sensitive=True)
        ).save)

    def test_current_request_is_preserved(self):
        p = compile_context("  Recheck   this  ", self.state)
        self.assertEqual(p.request.raw, "Recheck this")


if __name__ == "__main__":
    unittest.main()
