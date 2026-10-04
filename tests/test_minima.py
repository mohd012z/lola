import unittest

from lola_minima import MinimaLevel, MinimaRequest, select_minimum_route


class MinimaM0Tests(unittest.TestCase):
    def request(self, **overrides):
        data = {
            "authority_valid": True,
            "provenance_valid": True,
            "already_satisfied": False,
            "deterministic_direct": False,
            "direct_route_id": "",
        }
        data.update(overrides)
        return MinimaRequest(**data)

    def test_already_satisfied_selects_m0(self):
        out = select_minimum_route(self.request(already_satisfied=True))
        self.assertEqual(out.level, MinimaLevel.M0)
        self.assertEqual(out.reason_code, "ALREADY_SATISFIED")

    def test_explicit_deterministic_direct_selects_m0(self):
        out = select_minimum_route(self.request(
            deterministic_direct=True, direct_route_id="native:constant"))
        self.assertEqual(out.level, MinimaLevel.M0)
        self.assertEqual(out.route_id, "native:constant")
        self.assertEqual(out.reason_code, "DETERMINISTIC_DIRECT")

    def test_missing_direct_route_id_fails_closed(self):
        out = select_minimum_route(self.request(deterministic_direct=True))
        self.assertIsNone(out.level)
        self.assertEqual(out.reason_code, "INVALID_DIRECT_ROUTE")

    def test_invalid_authority_fails_closed_before_routing(self):
        out = select_minimum_route(self.request(
            authority_valid=False, already_satisfied=True))
        self.assertIsNone(out.level)
        self.assertEqual(out.reason_code, "AUTHORITY_INVALID")

    def test_invalid_provenance_fails_closed_before_routing(self):
        out = select_minimum_route(self.request(
            provenance_valid=False, already_satisfied=True))
        self.assertIsNone(out.level)
        self.assertEqual(out.reason_code, "PROVENANCE_INVALID")

    def test_unsatisfied_request_records_m0_rejection(self):
        out = select_minimum_route(self.request())
        self.assertIsNone(out.level)
        self.assertEqual(out.reason_code, "NO_ELIGIBLE_ROUTE")
        self.assertEqual(out.rejected_lower_levels, ("M0",))

    def test_selection_is_deterministic(self):
        req = self.request(deterministic_direct=True, direct_route_id="native:x")
        self.assertEqual(select_minimum_route(req), select_minimum_route(req))


if __name__ == "__main__":
    unittest.main()
