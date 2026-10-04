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
            "available_capabilities": (), "deterministic_route_id": "",
            "deterministic_route_eligible": False, "deterministic_evidence_sufficient": False,
            "deterministic_native_only": False,
        }
        data.update(overrides)
        return MinimaRequest(**data)

    def valid_reuse(self, **overrides):
        data = {"reusable_result_id": "result:42", "reuse_provenance_bound": True,
                "reuse_equivalence_verified": True, "reuse_evidence_verified": True,
                "reuse_environment_bound": True, "reuse_validity_known": True}
        data.update(overrides)
        return self.request(**data)

    def valid_m3(self, **overrides):
        data = {"deterministic_route_id": "stdlib:json", "deterministic_route_eligible": True,
                "deterministic_evidence_sufficient": True, "deterministic_native_only": True}
        data.update(overrides)
        return self.request(**data)

    def test_lower_levels_keep_priority(self):
        self.assertEqual(select_minimum_route(self.valid_m3(already_satisfied=True)).level, MinimaLevel.M0)
        self.assertEqual(select_minimum_route(self.valid_reuse(deterministic_route_id="stdlib:json", deterministic_route_eligible=True, deterministic_evidence_sufficient=True, deterministic_native_only=True)).level, MinimaLevel.M1)
        self.assertEqual(select_minimum_route(self.valid_m3(required_capability_id="pdf.extract", available_capabilities=("pdf.extract",))).level, MinimaLevel.M2)

    def test_native_deterministic_route_selects_m3(self):
        out = select_minimum_route(self.valid_m3())
        self.assertEqual(out.level, MinimaLevel.M3)
        self.assertEqual(out.route_id, "stdlib:json")
        self.assertEqual(out.reason_code, "DETERMINISTIC_NATIVE")
        self.assertEqual(out.rejected_lower_levels, ("M0", "M1", "M2"))

    def test_m3_requires_explicit_eligibility(self):
        out = select_minimum_route(self.valid_m3(deterministic_route_eligible=False))
        self.assertIsNone(out.level)
        self.assertIn("M3", out.rejected_lower_levels)

    def test_m3_requires_sufficient_evidence(self):
        out = select_minimum_route(self.valid_m3(deterministic_evidence_sufficient=False))
        self.assertIsNone(out.level)

    def test_m3_rejects_non_native_route(self):
        out = select_minimum_route(self.valid_m3(deterministic_native_only=False))
        self.assertIsNone(out.level)

    def test_m3_requires_route_identity(self):
        out = select_minimum_route(self.valid_m3(deterministic_route_id=""))
        self.assertIsNone(out.level)

    def test_m3_is_deterministic(self):
        req = self.valid_m3()
        self.assertEqual(select_minimum_route(req), select_minimum_route(req))


if __name__ == "__main__":
    unittest.main()
