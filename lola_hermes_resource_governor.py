"""H12: deterministic workload governor for low heat/RAM Android operation."""
from __future__ import annotations
from dataclasses import dataclass
from enum import IntEnum,Enum

class Thermal(IntEnum): NORMAL=0; WARM=1; HOT=2; SEVERE=3; CRITICAL=4
class Memory(IntEnum): NORMAL=0; MODERATE=1; LOW=2; CRITICAL=3
class Decision(str,Enum): RUN="RUN"; DEGRADE="DEGRADE"; QUEUE="QUEUE"; OFFLOAD="OFFLOAD"; CHECKPOINT="CHECKPOINT"; STOP="STOP"
@dataclass(frozen=True)
class Snapshot:
    thermal:Thermal=Thermal.NORMAL; memory:Memory=Memory.NORMAL; battery_pct:int=100; charging:bool=False; foreground:bool=True; online:bool=False
@dataclass(frozen=True)
class Budget:
    workers:int; inference_threads:int; context_tokens:int; browser_sessions:int; prefetch:bool; model_resident:bool; decision:Decision

class ResourceGovernor:
    def evaluate(self,s:Snapshot,remote_allowed:bool=False)->Budget:
        if s.thermal>=Thermal.CRITICAL:
            return Budget(0,0,0,0,False,False,Decision.STOP)
        if s.memory>=Memory.CRITICAL:
            return Budget(0,0,0,0,False,False,Decision.CHECKPOINT)
        if s.thermal>=Thermal.SEVERE or s.memory>=Memory.LOW:
            d=Decision.OFFLOAD if remote_allowed and s.online else Decision.QUEUE
            return Budget(1,1,2048,0,False,False,d)
        if s.thermal>=Thermal.HOT or (s.battery_pct<=15 and not s.charging):
            return Budget(1,1,2048,1,False,False,Decision.DEGRADE)
        if s.thermal>=Thermal.WARM or s.memory>=Memory.MODERATE or not s.foreground:
            return Budget(2,2,4096,1,False,True,Decision.DEGRADE)
        return Budget(3,3,8192,1,True,True,Decision.RUN)

    def cooldown_ms(self,s:Snapshot)->int:
        return {Thermal.NORMAL:0,Thermal.WARM:25,Thermal.HOT:75,Thermal.SEVERE:250,Thermal.CRITICAL:1000}[s.thermal]
