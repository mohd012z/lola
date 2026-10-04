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
            "deterministic_native_only": False, "kernel_fast_route_id": "",
            "kernel_fast_eligible": False, "kernel_fast_gap_explicit": False,
            "kernel_fast_evidence_target_reachable": False,
        }
        data.update(overrides)
        return MinimaRequest(**data)

    def valid_m4(self, **overrides):
        data = {"kernel_fast_route_id": "kernel:fast", "kernel_fast_eligible": True,
                "kernel_fast_gap_explicit": True, "kernel_fast_evidence_target_reachable": True}
        data.update(overrides)
        return self.request(**data)

    def test_kernel_fast_selects_m4_after_m0_m3_reject(self):
        out = select_minimum_route(self.valid_m4())
        self.assertEqual(out.level, MinimaLevel.M4)
        self.assertEqual(out.route_id, "kernel:fast")
        self.assertEqual(out.reason_code, "KERNEL_FAST_REASONING")
        self.assertEqual(out.rejected_lower_levels, ("M0", "M1", "M2", "M3"))

    def test_m4_requires_explicit_unresolved_gap(self):
        out = select_minimum_route(self.valid_m4(kernel_fast_gap_explicit=False))
        self.assertIsNone(out.level)
        self.assertIn("M4", out.rejected_lower_levels)

    def test_m4_requires_evidence_target_reachable(self):
        self.assertIsNone(select_minimum_route(self.valid_m4(kernel_fast_evidence_target_reachable=False)).level)

    def test_m4_requires_eligibility_and_route_identity(self):
        self.assertIsNone(select_minimum_route(self.valid_m4(kernel_fast_eligible=False)).level)
        self.assertIsNone(select_minimum_route(self.valid_m4(kernel_fast_route_id="")).level)

    def test_m3_still_wins_over_m4(self):
        out = select_minimum_route(self.valid_m4(
            deterministic_route_id="stdlib:json", deterministic_route_eligible=True,
            deterministic_evidence_sufficient=True, deterministic_native_only=True))
        self.assertEqual(out.level, MinimaLevel.M3)

    def test_m4_selection_is_deterministic(self):
        req = self.valid_m4()
        self.assertEqual(select_minimum_route(req), select_minimum_route(req))


if __name__ == "__main__":
    unittest.main()
