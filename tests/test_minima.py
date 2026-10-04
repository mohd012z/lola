import unittest

from lola_minima import MinimaLevel, MinimaRequest, select_minimum_route


class MinimaTests(unittest.TestCase):
    def request(self, **overrides):
        data = {
            "authority_valid": True,
            "provenance_valid": True,
            "already_satisfied": False,
            "deterministic_direct": False,
            "direct_route_id": "",
            "reusable_result_id": "",
            "reuse_provenance_bound": False,
            "reuse_equivalence_verified": False,
            "reuse_evidence_verified": False,
            "reuse_environment_bound": False,
            "reuse_validity_known": False,
            "reuse_stale": False,
            "reuse_contradicted": False,
        }
        data.update(overrides)
        return MinimaRequest(**data)

    def valid_reuse(self, **overrides):
        data = {
            "reusable_result_id": "result:42",
            "reuse_provenance_bound": True,
            "reuse_equivalence_verified": True,
            "reuse_evidence_verified": True,
            "reuse_environment_bound": True,
            "reuse_validity_known": True,
        }
        data.update(overrides)
        return self.request(**data)

    def test_already_satisfied_selects_m0(self):
        out = select_minimum_route(self.request(already_satisfied=True))
        self.assertEqual(out.level, MinimaLevel.M0)
        self.assertEqual(out.reason_code, "ALREADY_SATISFIED")

    def test_explicit_deterministic_direct_selects_m0(self):
        out = select_minimum_route(self.request(
            deterministic_direct=True, direct_route_id="native:constant"))
        self.assertEqual(out.level, MinimaLevel.M0)
        self.assertEqual(out.route_id, "native:constant")

    def test_invalid_authority_and_provenance_fail_closed(self):
        self.assertEqual(select_minimum_route(self.request(authority_valid=False)).reason_code, "AUTHORITY_INVALID")
        self.assertEqual(select_minimum_route(self.request(provenance_valid=False)).reason_code, "PROVENANCE_INVALID")

    def test_valid_verified_reuse_selects_m1(self):
        out = select_minimum_route(self.valid_reuse())
        self.assertEqual(out.level, MinimaLevel.M1)
        self.assertEqual(out.route_id, "result:42")
        self.assertEqual(out.reason_code, "VERIFIED_REUSE")
        self.assertEqual(out.rejected_lower_levels, ("M0",))

    def test_m0_still_wins_over_valid_m1(self):
        out = select_minimum_route(self.valid_reuse(already_satisfied=True))
        self.assertEqual(out.level, MinimaLevel.M0)

    def test_stale_reuse_is_rejected(self):
        out = select_minimum_route(self.valid_reuse(reuse_stale=True))
        self.assertIsNone(out.level)
        self.assertIn("M1", out.rejected_lower_levels)

    def test_contradicted_reuse_is_rejected(self):
        out = select_minimum_route(self.valid_reuse(reuse_contradicted=True))
        self.assertIsNone(out.level)
        self.assertIn("M1", out.rejected_lower_levels)

    def test_unbound_or_unknown_reuse_is_rejected(self):
        fields = (
            "reuse_provenance_bound",
            "reuse_equivalence_verified",
            "reuse_evidence_verified",
            "reuse_environment_bound",
            "reuse_validity_known",
        )
        for field in fields:
            with self.subTest(field=field):
                out = select_minimum_route(self.valid_reuse(**{field: False}))
                self.assertIsNone(out.level)
                self.assertIn("M1", out.rejected_lower_levels)

    def test_similarity_or_identity_without_equivalence_is_insufficient(self):
        out = select_minimum_route(self.valid_reuse(reuse_equivalence_verified=False))
        self.assertIsNone(out.level)

    def test_empty_reuse_identity_cannot_select_m1(self):
        out = select_minimum_route(self.valid_reuse(reusable_result_id=""))
        self.assertIsNone(out.level)

    def test_selection_is_deterministic(self):
        req = self.valid_reuse()
        self.assertEqual(select_minimum_route(req), select_minimum_route(req))


if __name__ == "__main__":
    unittest.main()
