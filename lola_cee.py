"""CEE v0.1 — five deterministic operators over the logical LCF prototype."""
from __future__ import annotations
from dataclasses import dataclass
from lola_cognitive_store import CognitiveStore, Relation
from lola_cognitive_blackboard import Blackboard

@dataclass(frozen=True)
class CausalResult:
    root_cause: str | None
    chain: tuple[str,...]
    evidence_ids: tuple[str,...]
    status: str

def lookup(store:CognitiveStore, entity_id:str) -> tuple[Relation,...]:
    return store.outgoing(entity_id)

def graph_expand(store:CognitiveStore, entity_id:str) -> tuple[str,...]:
    nodes={r.target for r in store.outgoing(entity_id)}
    nodes.update(r.source for r in store.incoming(entity_id))
    return tuple(sorted(nodes))

def rule_execute(condition:bool, conclusion:str, board:Blackboard, evidence_ids=()) -> bool:
    if not condition: return False
    if conclusion not in board.hypotheses: board.hypotheses.append(conclusion)
    board.evidence_ids.update(str(x) for x in evidence_ids)
    board.record("RULE:"+conclusion)
    return True

def constraint_filter(candidates, rejected) -> tuple[str,...]:
    deny=set(rejected)
    return tuple(sorted({str(x) for x in candidates if str(x) not in deny}))

def causal_trace_upstream(store:CognitiveStore, failed_entity:str, abnormal:dict[str,bool],
                          max_depth:int=32) -> CausalResult:
    """Trace DEPENDS_ON edges upstream and return first observed abnormal dependency.

    Fails closed on cycles/depth and ignores non-VALIDATED relations.
    """
    chain=[failed_entity]; evidence=[]; seen={failed_entity}; current=failed_entity
    for _ in range(max_depth):
        deps=[r for r in store.outgoing(current,"DEPENDS_ON") if r.state=="VALIDATED"]
        if not deps:
            return CausalResult(None,tuple(chain),tuple(sorted(set(evidence))),"UNKNOWN")
        # v0.1 is deliberately deterministic: ambiguous topology is not guessed.
        if len(deps)!=1:
            return CausalResult(None,tuple(chain),tuple(sorted(set(evidence))),"AMBIGUOUS")
        rel=deps[0]; evidence.append(rel.evidence_id); current=rel.target
        if current in seen:
            return CausalResult(None,tuple(chain),tuple(sorted(set(evidence))),"CYCLE")
        seen.add(current); chain.append(current)
        if abnormal.get(current) is True:
            return CausalResult(current,tuple(chain),tuple(sorted(set(evidence))),"ROOT_CAUSE")
    return CausalResult(None,tuple(chain),tuple(sorted(set(evidence))),"DEPTH_LIMIT")
