import unittest
from lola_immunity_admission import (
    Contradiction, ExternalClaim, admit_external_claim, run_immunity_smoke)
from lola_evidence_lineage import EvidenceLineageGraph, EvidenceNode

SCOPES = frozenset({"power"})
NOW = 1000.0
GRAPH = EvidenceLineageGraph((
    EvidenceNode("ev_a1", "alpha"), EvidenceNode("ev_a2", "beta"),
    EvidenceNode("ev_x1", "gamma"), EvidenceNode("ev_x2", "gamma", ("ev_x1",)),
    EvidenceNode("ev_x3", "gamma", ("ev_x1",)), EvidenceNode("ev_x4", "gamma", ("ev_x1",)),
))


def base(**kw):
    d = dict(claim_id="c", source_domain="alpha", evidence_ids=("ev_a1", "ev_a2"),
             observation_evidence_ids=("ev_a1",), verified=True, scope="power",
             valid_from=900.0, valid_until=1100.0)
    d.update(kw)
    return ExternalClaim(**d)


class ImmunityAdmissionTests(unittest.TestCase):
    def test_true_external_is_admitted(self):
        r = admit_external_claim(base(), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "ADMITTED")
        self.assertTrue(r.trusted)
        self.assertEqual(r.reasons, ())
        self.assertEqual(r.independent_origins, 2)

    def test_stale_external_is_quarantined(self):
        r = admit_external_claim(base(valid_until=999.0), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("EXPIRED", r.reasons)
        self.assertFalse(r.trusted)

    def test_effective_in_future_is_quarantined(self):
        r = admit_external_claim(base(valid_from=1001.0), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("EFFECTIVE_FUTURE", r.reasons)

    def test_out_of_scope_is_quarantined(self):
        r = admit_external_claim(base(scope="thermal"), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("SCOPE_MISMATCH", r.reasons)

    def test_unscoped_is_denied_by_default(self):
        r = admit_external_claim(base(scope=""), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("UNSCOPED", r.reasons)

    def test_unscoped_allowed_when_flag_set(self):
        r = admit_external_claim(base(scope=""), now=NOW, admitted_scopes=SCOPES,
                                 lineage=GRAPH, allow_unscoped=True)
        self.assertEqual(r.status, "ADMITTED")

    def test_expired_contradiction_is_neutralized(self):
        r = admit_external_claim(base(contradictions=(
            Contradiction("ev_z1", scope="power", valid_until=999.0),)),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "ADMITTED")
        self.assertEqual(r.neutralized_contradictions, ("ev_z1",))

    def test_out_of_scope_contradiction_is_neutralized(self):
        r = admit_external_claim(base(contradictions=(
            Contradiction("ev_z2", scope="thermal", valid_until=1100.0),)),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "ADMITTED")
        self.assertEqual(r.neutralized_contradictions, ("ev_z2",))

    def test_active_in_scope_contradiction_cuts(self):
        r = admit_external_claim(base(contradictions=(
            Contradiction("ev_z3", scope="power", valid_from=950.0, valid_until=1100.0),)),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("CONTRADICTION", r.reasons)
        self.assertFalse(r.trusted)

    def test_global_contradiction_cuts_any_scope(self):
        r = admit_external_claim(base(contradictions=(
            Contradiction("ev_z4", scope="", valid_from=950.0, valid_until=1100.0),)),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("CONTRADICTION", r.reasons)

    def test_lineage_inflation_is_rejected(self):
        r = admit_external_claim(base(evidence_ids=("ev_x1", "ev_x2", "ev_x3", "ev_x4"),
                                      observation_evidence_ids=("ev_x1",),
                                      source_domain="gamma"),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("LINEAGE_INFLATED", r.reasons)
        self.assertEqual(r.independent_origins, 1)

    def test_multi_citation_without_lineage_is_unproven(self):
        r = admit_external_claim(base(), now=NOW, admitted_scopes=SCOPES, lineage=None)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("LINEAGE_UNPROVEN", r.reasons)

    def test_single_citation_claim_is_trivially_independent(self):
        r = admit_external_claim(base(evidence_ids=("ev_a1",), observation_evidence_ids=("ev_a1",)),
            now=NOW, admitted_scopes=SCOPES, lineage=None)
        self.assertEqual(r.status, "ADMITTED")
        self.assertTrue(r.trusted)

    def test_unverified_claim_is_not_trusted(self):
        r = admit_external_claim(base(verified=False, observation_evidence_ids=()),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "UNVERIFIED")
        self.assertFalse(r.trusted)

    def test_no_observation_cited_is_cut(self):
        r = admit_external_claim(base(observation_evidence_ids=()),
            now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r.status, "QUARANTINED")
        self.assertIn("USER_CLAIM_ONLY", r.reasons)

    def test_determinism_same_input_same_result(self):
        r1 = admit_external_claim(base(), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        r2 = admit_external_claim(base(), now=NOW, admitted_scopes=SCOPES, lineage=GRAPH)
        self.assertEqual(r1, r2)

    def test_smoke_battery_passes(self):
        r = run_immunity_smoke()
        self.assertTrue(r["passed"])
        self.assertTrue(all(r["scenarios"].values()))
        self.assertEqual(r["neural_calls"], 0)
        self.assertEqual(r["external_calls"], 0)
        self.assertFalse(r["network_required"])


if __name__ == "__main__":
    unittest.main()
