import unittest
from lola_cir import CognitiveIR, Entity, Observation
from lola_cognitive_store import CognitiveStore, Relation
from lola_cognitive_blackboard import Blackboard
from lola_cee import causal_trace_upstream, constraint_filter, graph_expand, rule_execute
from lola_lcf_cee_smoke import run_lcf_cee_smoke

class CirTests(unittest.TestCase):
    def test_normalization_is_deterministic_and_deduplicates(self):
        e=Entity("motor","load","LOAD")
        o=Observation("o1","motor","voltage","0","ev1")
        cir=CognitiveIR(" diagnose ",(e,e),(o,o),("cause","cause"),{"z":"2","a":"1"}).normalized()
        self.assertEqual(cir.goal,"diagnose")
        self.assertEqual(cir.entities,(e,))
        self.assertEqual(cir.observations,(o,))
        self.assertEqual(cir.unknowns,("cause",))
        self.assertEqual(list(cir.constraints),["a","z"])
    def test_observation_requires_evidence(self):
        with self.assertRaises(ValueError):
            Observation("o","x","state","bad","")

class StoreAndCeeTests(unittest.TestCase):
    def setUp(self):
        self.store=CognitiveStore()
        for eid,kind,function in (("battery","source","SOURCE"),("fuse","protection","PROTECTION"),("motor","load","LOAD")):
            self.store.add_entity(eid,kind,function)
        self.store.add_relation(Relation("motor","DEPENDS_ON","fuse","e1"))
        self.store.add_relation(Relation("fuse","DEPENDS_ON","battery","e2"))
    def tearDown(self): self.store.close()
    def test_causal_trace_finds_first_observed_abnormal_upstream(self):
        r=causal_trace_upstream(self.store,"motor",{"fuse":True,"battery":False})
        self.assertEqual(r.root_cause,"fuse")
        self.assertEqual(r.chain,("motor","fuse"))
        self.assertEqual(r.status,"ROOT_CAUSE")
    def test_unknown_is_preferred_to_guess(self):
        r=causal_trace_upstream(self.store,"motor",{})
        self.assertIsNone(r.root_cause)
        self.assertEqual(r.status,"UNKNOWN")
    def test_ambiguous_topology_fails_closed(self):
        self.store.add_entity("relay","control","CONTROL")
        self.store.add_relation(Relation("motor","DEPENDS_ON","relay","e3"))
        r=causal_trace_upstream(self.store,"motor",{"fuse":True,"relay":False})
        self.assertEqual(r.status,"AMBIGUOUS")
        self.assertIsNone(r.root_cause)
    def test_graph_rule_constraint_operators_are_deterministic(self):
        self.assertEqual(graph_expand(self.store,"fuse"),("battery","motor"))
        self.assertEqual(constraint_filter(["b","a","b"],["b"]),("a",))
        b=Blackboard("diagnose")
        self.assertTrue(rule_execute(True,"check protection",b,("e1",)))
        self.assertEqual(b.snapshot()["evidence_ids"],["e1"])

class SmokeTests(unittest.TestCase):
    def test_s0_is_sovereign_and_observation_fused(self):
        r=run_lcf_cee_smoke()
        self.assertTrue(r["passed"])
        self.assertEqual(r["root_cause"],"fuse")
        self.assertEqual(r["neural_calls"],0)
        self.assertEqual(r["external_calls"],0)
        self.assertFalse(r["network_required"])
        self.assertEqual(r["fuse"]["result"],"PASS")

if __name__=="__main__":
    unittest.main()
