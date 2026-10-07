"""P5 — structural transfer: the S0 causal operator generalizes across renamed entities.

Teach a canonical 3-node causal chain (SOURCE -> PROTECTION -> LOAD) and prove the
SAME deterministic CEE operator diagnoses two UNSEEN chains that share zero entity
names with the training chain. The operator follows the DEPENDS_ON topology + the
role position of the abnormal node, never the literal names. If it cannot close the
gap it fails closed (UNKNOWN / AMBIGUOUS) instead of guessing.

Zero neural calls, zero external calls, no network required.
"""
from __future__ import annotations
from dataclasses import dataclass
from lola_cognitive_store import CognitiveStore, Relation
from lola_cee import causal_trace_upstream


@dataclass(frozen=True)
class Chain:
    """A canonical causal chain: load DEPENDS_ON protection DEPENDS_ON source."""
    source: str
    protection: str
    load: str
    evidence_prefix: str

    def build(self, store: CognitiveStore) -> None:
        store.add_entity(self.source, "source", "SOURCE")
        store.add_entity(self.protection, "protection", "PROTECTION")
        store.add_entity(self.load, "load", "LOAD")
        store.add_relation(Relation(self.load, "DEPENDS_ON", self.protection,
                                    self.evidence_prefix + "_dep_load_prot"))
        store.add_relation(Relation(self.protection, "DEPENDS_ON", self.source,
                                    self.evidence_prefix + "_dep_prot_src"))


def diagnose(store: CognitiveStore, chain: Chain) -> "tuple[str | None, tuple[str, ...], str]":
    """Diagnose a failing load; the protection node is the observed abnormal one.

    Returns (root_cause, causal_chain, status).
    """
    abnormal = {chain.load: True, chain.protection: True, chain.source: False}
    r = causal_trace_upstream(store, chain.load, abnormal)
    return r.root_cause, r.chain, r.status


def run_structural_transfer_smoke() -> dict:
    store = CognitiveStore()
    try:
        # TEACH — the canonical chain the operator is "trained" on.
        teach = Chain("battery", "fuse", "motor", "t")
        teach.build(store)
        t_root, t_chain, t_status = diagnose(store, teach)
        teach_ok = (t_root == "fuse" and t_chain == ("motor", "fuse") and t_status == "ROOT_CAUSE")

        # TRANSFER — two unseen chains, zero entity names shared with `teach`.
        transfer_a = Chain("mains", "breaker", "pump", "a")
        transfer_a.build(store)
        a_root, a_chain, a_status = diagnose(store, transfer_a)
        a_ok = (a_root == "breaker" and a_chain == ("pump", "breaker") and a_status == "ROOT_CAUSE")

        transfer_b = Chain("hydraulic_supply", "valve", "actuator", "b")
        transfer_b.build(store)
        b_root, b_chain, b_status = diagnose(store, transfer_b)
        b_ok = (b_root == "valve" and b_chain == ("actuator", "valve") and b_status == "ROOT_CAUSE")

        # Structural proof: no entity name is shared across the three chains.
        names = {teach.source, teach.protection, teach.load,
                 transfer_a.source, transfer_a.protection, transfer_a.load,
                 transfer_b.source, transfer_b.protection, transfer_b.load}
        no_name_overlap = len(names) == 9

        # Fail-closed control 1: nothing observed abnormal -> UNKNOWN (no guess).
        quiet = Chain("quiet_source", "quiet_prot", "quiet_load", "q")
        quiet.build(store)
        qr = causal_trace_upstream(store, quiet.load,
                                   {quiet.load: True, quiet.protection: False, quiet.source: False})
        unknown_ok = qr.root_cause is None and qr.status == "UNKNOWN"

        # Fail-closed control 2: two parallel protection paths -> AMBIGUOUS (no guess).
        amb = Chain("amb_source", "amb_prot", "amb_load", "m")
        amb.build(store)
        store.add_entity("amb_prot2", "protection", "PROTECTION")
        store.add_relation(Relation(amb.load, "DEPENDS_ON", "amb_prot2", "m_dep_load_prot2"))
        ar = causal_trace_upstream(store, amb.load,
                                   {amb.load: True, amb.protection: True, "amb_prot2": False, amb.source: False})
        ambiguous_ok = ar.root_cause is None and ar.status == "AMBIGUOUS"

        passed = all([teach_ok, a_ok, b_ok, no_name_overlap, unknown_ok, ambiguous_ok])
        return {
            "passed": passed,
            "mode": "P5-STRUCTURAL-TRANSFER",
            "teach": {"root_cause": t_root, "chain": list(t_chain), "status": t_status, "ok": teach_ok},
            "transfer_a": {"entities": [transfer_a.source, transfer_a.protection, transfer_a.load], "root_cause": a_root,
                           "chain": list(a_chain), "status": a_status, "ok": a_ok},
            "transfer_b": {"entities": [transfer_b.source, transfer_b.protection, transfer_b.load], "root_cause": b_root,
                           "chain": list(b_chain), "status": b_status, "ok": b_ok},
            "no_name_overlap": no_name_overlap,
            "fail_closed_unknown": unknown_ok,
            "fail_closed_ambiguous": ambiguous_ok,
            "neural_calls": 0,
            "external_calls": 0,
            "network_required": False,
        }
    finally:
        store.close()


if __name__ == "__main__":
    import json
    print(json.dumps(run_structural_transfer_smoke(), indent=2, sort_keys=True))
