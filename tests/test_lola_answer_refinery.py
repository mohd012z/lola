import unittest

from lola_answer_refinery import refine_answer, run_answer_refinery_smoke
from lola_runtime_loop import run_loop


class AnswerRefineryTests(unittest.TestCase):
    def report(self):
        return run_loop(
            "why does the build fail",
            verified_state={"why does the build fail": "missing dependency"},
        )

    def test_direct_answer_first(self):
        out = refine_answer(self.report(), content={"Finding": "Missing dependency."})
        self.assertEqual(out.lead, "Missing dependency.")

    def test_evidence_and_confidence_are_immutable_inputs(self):
        report = self.report()
        out = refine_answer(report, content={"Finding": "Missing dependency."})
        self.assertEqual(out.evidence_ids, report.evidence_ids)
        self.assertEqual(out.confidence, report.confidence)

    def test_required_plan_order_survives(self):
        report = self.report()
        out = refine_answer(report)
        self.assertEqual(tuple(x.title for x in out.sections), report.planned_sections)
        self.assertTrue(all(x.required for x in out.sections))

    def test_exact_duplicate_sentences_removed(self):
        out = refine_answer(
            self.report(),
            content={"Finding": "Missing dependency. Missing dependency. Build stops."},
        )
        self.assertEqual(out.sections[0].text, "Missing dependency. Build stops.")

    def test_unknowns_are_explicit(self):
        out = refine_answer(self.report(), unknowns=("Package version", "Platform"))
        self.assertEqual(out.unknowns, ("Package version", "Platform"))
        unknown_section = next(x for x in out.sections if x.title == "Unknowns")
        self.assertIn("Package version", unknown_section.text)

    def test_unverified_answer_is_labelled(self):
        report = run_loop("hello")
        out = refine_answer(report)
        self.assertTrue(out.lead.startswith("Unverified:"))

    def test_compact_style_keeps_required_sections(self):
        report = self.report()
        out = refine_answer(report, style="COMPACT")
        self.assertEqual(tuple(x.title for x in out.sections), report.planned_sections)

    def test_smoke(self):
        result = run_answer_refinery_smoke()
        self.assertTrue(result["passed"], result["checks"])


if __name__ == "__main__":
    unittest.main()
