from __future__ import annotations
from dataclasses import dataclass
from enum import Enum
class ResourceDecision(str,Enum): RUN='RUN'; DEGRADE='DEGRADE'; QUEUE='QUEUE'; OFFLOAD='OFFLOAD'; CHECKPOINT='CHECKPOINT'; STOP='STOP'
@dataclass(frozen=True)
class ResourceSnapshot:
    thermal:int=0; memory:int=0; battery:int=100; charging:bool=False; foreground:bool=True; network:bool=True
@dataclass(frozen=True)
class TaskCost: cpu:int=1; ram:int=1; network:int=0; offloadable:bool=False
@dataclass(frozen=True)
class ExecutionBudget:
    decision:ResourceDecision; workers:int; inference_threads:int; context_tokens:int; browser_sessions:int; duty_cycle:float
class ResourceGovernor:
    def __init__(self): self._last_level=0; self._subscribers=[]
    def subscribe(self,fn): self._subscribers.append(fn)
    def evaluate(self,s:ResourceSnapshot,c:TaskCost,allow_offload:bool=False)->ExecutionBudget:
        level=max(s.thermal,s.memory)
        if not s.foreground and c.cpu>1: level=max(level,2)
        if s.battery<15 and not s.charging: level=max(level,2)
        if self._last_level>=3 and level==2: level=3
        self._last_level=level
        if level>=4: b=ExecutionBudget(ResourceDecision.STOP,0,0,0,0,0.0)
        elif level==3:
            d=ResourceDecision.OFFLOAD if allow_offload and c.offloadable and s.network else ResourceDecision.CHECKPOINT
            b=ExecutionBudget(d,1,1,2048,0,.35)
        elif level==2: b=ExecutionBudget(ResourceDecision.DEGRADE,1,2,4096,1,.55)
        elif level==1: b=ExecutionBudget(ResourceDecision.DEGRADE,2,3,6144,1,.75)
        else: b=ExecutionBudget(ResourceDecision.RUN,3,4,8192,1,1.0)
        for fn in tuple(self._subscribers): fn(b)
        return b
