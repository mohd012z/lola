from __future__ import annotations
from dataclasses import dataclass
from lola_v2_capabilities import CapabilityRegistry,CapabilityState
from lola_v2_resource_governor import ResourceGovernor,ResourceSnapshot,TaskCost,ResourceDecision
@dataclass(frozen=True)
class CapabilityRequest: capability_id:str; payload:object; required_permission:str|None=None; cost:TaskCost=TaskCost()
@dataclass(frozen=True)
class CapabilityResult: capability_id:str; value:object; decision:str; evidence:tuple=()
class CapabilityRouter:
    def __init__(self,registry:CapabilityRegistry,governor:ResourceGovernor): self.registry=registry; self.governor=governor
    def execute(self,request:CapabilityRequest,session,snapshot:ResourceSnapshot):
        if request.required_permission and request.required_permission not in session.capabilities: raise PermissionError(request.required_permission)
        budget=self.governor.evaluate(snapshot,request.cost,session.allow_offload)
        if budget.decision in (ResourceDecision.STOP,ResourceDecision.QUEUE,ResourceDecision.CHECKPOINT): return CapabilityResult(request.capability_id,None,budget.decision.value)
        backend=self.registry.load(request.capability_id); spec=self.registry._items[request.capability_id]; spec.state=CapabilityState.RUNNING
        try:
            value=backend(request.payload,budget) if callable(backend) else backend.execute(request.payload,budget)
            return CapabilityResult(request.capability_id,value,budget.decision.value,(value,))
        finally:
            if spec.state==CapabilityState.RUNNING: spec.state=CapabilityState.READY
class CognitiveRouter:
    def route(self,cache_hit=False,fts_hit=False,needs_fresh=False,multi_step=False):
        if cache_hit:return 'cache'
        if fts_hit and not needs_fresh:return 'retrieval'
        if multi_step:return 'taskgraph'
        if needs_fresh:return 'research'
        return 'reason'
