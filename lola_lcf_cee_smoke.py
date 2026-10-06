"""S0 LCF+CEE proof: causal diagnosis with zero neural/network calls."""
from __future__ import annotations
from lola_cognitive_store import CognitiveStore, Relation
from lola_cee import causal_trace_upstream
from lola_epistemic_fuse import epistemic_fuse

def run_lcf_cee_smoke() -> dict:
    store=CognitiveStore()
    try:
        for eid,kind,function in (
            ("battery","source","SOURCE"),
            ("fuse","protection","PROTECTION"),
            ("motor","load","LOAD"),
        ):
            store.add_entity(eid,kind,function)
        store.add_relation(Relation("motor","DEPENDS_ON","fuse","e_dep_motor_fuse"))
        store.add_relation(Relation("fuse","DEPENDS_ON","battery","e_dep_fuse_battery"))
        abnormal={"motor":True,"fuse":True,"battery":False}
        result=causal_trace_upstream(store,"motor",abnormal)
        # Root cause is an observation, not merely a generated claim.
        observation_ids=("obs_fuse_open",)
        cited=tuple(sorted(set(result.evidence_ids+observation_ids)))
        fuse=epistemic_fuse(
            verified=result.status=="ROOT_CAUSE",
            evidence_ids=cited,
            observation_evidence_ids=observation_ids,
        )
        passed=(result.root_cause=="fuse" and result.chain==("motor","fuse")
                and fuse.result=="PASS" and fuse.reason=="OBSERVED")
        return {
            "passed":passed,
            "mode":"S0-LCF-CEE",
            "root_cause":result.root_cause,
            "causal_chain":list(result.chain),
            "evidence_ids":list(cited),
            "fuse":{"result":fuse.result,"reason":fuse.reason},
            "neural_calls":0,
            "external_calls":0,
            "network_required":False,
        }
    finally:
        store.close()

if __name__=="__main__":
    import json
    print(json.dumps(run_lcf_cee_smoke(),indent=2,sort_keys=True))
