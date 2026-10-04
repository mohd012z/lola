import unittest

from lola_minima import MinimaLevel, MinimaRequest, select_minimum_route


class MinimaTests(unittest.TestCase):
    def request(self, **overrides):
        data = {
            "authority_valid": True, "provenance_valid": True,
            "already_satisfied": False, "deterministic_direct": False,
            "direct_route_id": "", "reusable_result_id": "",
            "reuse_provenance_bound": False, "reuse_equivalence_verified": False,
            "reuse_evidence_verified": False, "reuse_environment_bound": False,
            "reuse_validity_known": False, "reuse_stale": False,
            "reuse_contradicted": False, "required_capability_id": "",
            "available_capabilities": (),
        }
        data.update(overrides)
        return MinimaRequest(**data)

    def valid_reuse(self, **overrides):
        data = {"reusable_result_id": "result:42", "reuse_provenance_bound": True,
                "reuse_equivalence_verified": True, "reuse_evidence_verified": True,
                "reuse_environment_bound": True, "reuse_validity_known": True}
        data.update(overrides)
        return self.request(**data)

    def test_m0_and_m1_ordering_remains(self):
        self.assertEqual(select_minimum_route(self.request(already_satisfied=True)).level, MinimaLevel.M0)
        self.assertEqual(select_minimum_route(self.valid_reuse()).level, MinimaLevel.M1)

    def test_exact_registered_capability_selects_m2(self):
        out = select_minimum_route(self.request(
            required_capability_id="pdf.extract",
            available_capabilities=("pdf.extract", "image.inspect")))
        self.assertEqual(out.level, MinimaLevel.M2)
        self.assertEqual(out.route_id, "pdf.extract")
        self.assertEqual(out.reason_code, "EXACT_CAPABILITY_REUSE")
        self.assertEqual(out.rejected_lower_levels, ("M0", "M1"))

    def test_partial_name_does_not_select_m2(self):
        out = select_minimum_route(self.request(
            required_capability_id="pdf.extract",
            available_capabilities=("pdf", "extract", "pdf.extract.v2")))
        self.assertIsNone(out.level)
        self.assertIn("M2", out.rejected_lower_levels)

    def test_empty_required_capability_does_not_select_m2(self):
        out = select_minimum_route(self.request(available_capabilities=("pdf.extract",)))
        self.assertIsNone(out.level)

    def test_m0_wins_over_m2(self):
        out = select_minimum_route(self.request(
            already_satisfied=True, required_capability_id="pdf.extract",
            available_capabilities=("pdf.extract",)))
        self.assertEqual(out.level, MinimaLevel.M0)

    def test_m1_wins_over_m2(self):
        out = select_minimum_route(self.valid_reuse(
            required_capability_id="pdf.extract",
            available_capabilities=("pdf.extract",)))
        self.assertEqual(out.level, MinimaLevel.M1)

    def test_duplicate_capability_entries_do_not_change_decision(self):
        a = select_minimum_route(self.request(
            required_capability_id="pdf.extract", available_capabilities=("pdf.extract",)))
        b = select_minimum_route(self.request(
            required_capability_id="pdf.extract", available_capabilities=("pdf.extract", "pdf.extract")))
        self.assertEqual(a.level, b.level)
        self.assertEqual(a.route_id, b.route_id)


if __name__ == "__main__":
    unittest.main()
