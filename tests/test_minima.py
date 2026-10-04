import unittest
from lola_minima import MinimaLevel,MinimaRequest,select_minimum_route
class MinimaCompleteTests(unittest.TestCase):
 def base(self,**k):
  d=dict(authority_valid=True,provenance_valid=True);d.update(k);return MinimaRequest(**d)
 def test_m0(self):self.assertEqual(select_minimum_route(self.base(already_satisfied=True)).level,MinimaLevel.M0)
 def test_m1(self):self.assertEqual(select_minimum_route(self.base(reusable_result_id="r",reuse_provenance_bound=True,reuse_equivalence_verified=True,reuse_evidence_verified=True,reuse_environment_bound=True,reuse_validity_known=True)).level,MinimaLevel.M1)
 def test_m2(self):self.assertEqual(select_minimum_route(self.base(required_capability_id="x",available_capabilities=("x",))).level,MinimaLevel.M2)
 def test_m3(self):self.assertEqual(select_minimum_route(self.base(deterministic_route_id="native:x",deterministic_route_eligible=True,deterministic_evidence_sufficient=True,deterministic_native_only=True)).level,MinimaLevel.M3)
 def test_m4(self):self.assertEqual(select_minimum_route(self.base(kernel_fast_route_id="kernel:fast",kernel_fast_eligible=True,kernel_fast_gap_explicit=True,kernel_fast_evidence_target_reachable=True)).level,MinimaLevel.M4)
 def test_m5(self):self.assertEqual(select_minimum_route(self.base(local_model_route_id="local:q",local_model_available=True,local_model_eligible=True,local_model_gap_explicit=True,local_model_evidence_target_reachable=True)).level,MinimaLevel.M5)
 def test_m5_failure_stops_network_escalation(self):
  o=select_minimum_route(self.base(local_model_failed=True,external_route_id="cloud:x",external_authorized=True,external_eligible=True,external_gap_explicit=True,external_staged_research_ready=True,external_privacy_allowed=True,external_evidence_target_reachable=True));self.assertIsNone(o.level);self.assertEqual(o.reason_code,"LOCAL_MODEL_FAILED_NO_NETWORK_FALLBACK")
 def test_m6(self):self.assertEqual(select_minimum_route(self.base(specialist_route_id="aura:image",specialist_eligible=True,specialist_gap_explicit=True,specialist_required_modality=True,specialist_evidence_target_reachable=True,specialist_bounded=True)).level,MinimaLevel.M6)
 def test_m7(self):self.assertEqual(select_minimum_route(self.base(agent_route_id="agents:2",agent_eligible=True,agent_gap_explicit=True,agent_independent_work=True,agent_dependency_graph_acyclic=True,agent_count=2,agent_count_minimal=True,agent_verifier_required=True,agent_verifier_present=True)).level,MinimaLevel.M7)
 def test_m7_rejects_cycle(self):self.assertIsNone(select_minimum_route(self.base(agent_route_id="agents:2",agent_eligible=True,agent_gap_explicit=True,agent_independent_work=True,agent_dependency_graph_acyclic=False,agent_count=2,agent_count_minimal=True)).level)
 def test_m8(self):self.assertEqual(select_minimum_route(self.base(external_route_id="research:web",external_authorized=True,external_eligible=True,external_gap_explicit=True,external_staged_research_ready=True,external_privacy_allowed=True,external_evidence_target_reachable=True)).level,MinimaLevel.M8)
 def test_m8_requires_novelty_freeze_when_required(self):self.assertIsNone(select_minimum_route(self.base(external_route_id="research:web",external_authorized=True,external_eligible=True,external_gap_explicit=True,external_staged_research_ready=True,external_privacy_allowed=True,external_evidence_target_reachable=True,novelty_freeze_required=True,novelty_frozen=False)).level)
 def test_authority_and_provenance_fail_closed(self):
  self.assertEqual(select_minimum_route(self.base(authority_valid=False)).reason_code,"AUTHORITY_INVALID");self.assertEqual(select_minimum_route(self.base(provenance_valid=False)).reason_code,"PROVENANCE_INVALID")
 def test_ordering_cheapest_wins(self):
  r=self.base(deterministic_route_id="native:x",deterministic_route_eligible=True,deterministic_evidence_sufficient=True,deterministic_native_only=True,external_route_id="web",external_authorized=True,external_eligible=True,external_gap_explicit=True,external_staged_research_ready=True,external_privacy_allowed=True,external_evidence_target_reachable=True);self.assertEqual(select_minimum_route(r).level,MinimaLevel.M3)
 def test_repeatable(self):
  r=self.base(external_route_id="web",external_authorized=True,external_eligible=True,external_gap_explicit=True,external_staged_research_ready=True,external_privacy_allowed=True,external_evidence_target_reachable=True);self.assertEqual(select_minimum_route(r),select_minimum_route(r))
if __name__=="__main__":unittest.main()
