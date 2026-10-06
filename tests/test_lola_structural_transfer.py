import unittest
from lola_structural_transfer import Chain, diagnose, run_structural_transfer_smoke
from lola_cognitive_store import CognitiveStore, Relation
from lola_cee import causal_trace_upstream


class StructuralTransferTests(unittest.TestCase):
    def test_operator_follows_structure_not_names(self):
        store = CognitiveStore()
        try:
            a = Chain("mains", "breaker", "pump", "a")
            a.build(store)
            root, chain, status = diagnose(store, a)
            self.assertEqual(root, "breaker")
            self.assertEqual(chain, ("pump", "breaker"))
            self.assertEqual(status, "ROOT_CAUSE")
        finally:
            store.close()

    def test_second_unseen_chain_also_transfers(self):
        store = CognitiveStore()
        try:
            b = Chain("hydraulic_supply", "valve", "actuator", "b")
            b.build(store)
            root, chain, status = diagnose(store, b)
            self.assertEqual(root, "valve")
            self.assertEqual(chain, ("actuator", "valve"))
            self.assertEqual(status, "ROOT_CAUSE")
        finally:
            store.close()

    def test_no_entity_name_shared_across_chains(self):
        a = Chain("battery", "fuse", "motor", "t")
        b = Chain("mains", "breaker", "pump", "a")
        c = Chain("hydraulic_supply", "valve", "actuator", "b")
        names = {a.source, a.protection, a.load, b.source, b.protection, b.load,
                 c.source, c.protection, c.load}
        self.assertEqual(len(names), 9)

    def test_unknown_when_nothing_observed_abnormal(self):
        store = CognitiveStore()
        try:
            q = Chain("quiet_source", "quiet_prot", "quiet_load", "q")
            q.build(store)
            r = causal_trace_upstream(store, q.load,
                                      {q.load: True, q.protection: False, q.source: False})
            self.assertIsNone(r.root_cause)
            self.assertEqual(r.status, "UNKNOWN")
        finally:
            store.close()

    def test_ambiguous_when_two_protection_paths(self):
        store = CognitiveStore()
        try:
            m = Chain("amb_source", "amb_prot", "amb_load", "m")
            m.build(store)
            store.add_entity("amb_prot2", "protection", "PROTECTION")
            store.add_relation(Relation(m.load, "DEPENDS_ON", "amb_prot2", "m_dep_load_prot2"))
            r = causal_trace_upstream(store, m.load,
                                      {m.load: True, m.protection: True, "amb_prot2": False, m.source: False})
            self.assertIsNone(r.root_cause)
            self.assertEqual(r.status, "AMBIGUOUS")
        finally:
            store.close()

    def test_smoke_is_sovereign(self):
        r = run_structural_transfer_smoke()
        self.assertTrue(r["passed"])
        self.assertEqual(r["teach"]["ok"], True)
        self.assertEqual(r["transfer_a"]["ok"], True)
        self.assertEqual(r["transfer_b"]["ok"], True)
        self.assertTrue(r["no_name_overlap"])
        self.assertTrue(r["fail_closed_unknown"])
        self.assertTrue(r["fail_closed_ambiguous"])
        self.assertEqual(r["neural_calls"], 0)
        self.assertEqual(r["external_calls"], 0)
        self.assertFalse(r["network_required"])


if __name__ == "__main__":
    unittest.main()
