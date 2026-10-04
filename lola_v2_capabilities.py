from __future__ import annotations
from dataclasses import dataclass,field
from enum import Enum
from typing import Callable,Any
class CapabilityState(str,Enum):
    ABSENT='ABSENT'; CONTRACT_ONLY='CONTRACT_ONLY'; AVAILABLE='AVAILABLE'; READY='READY'; RUNNING='RUNNING'; DEGRADED='DEGRADED'; VERIFIED='VERIFIED'; FAILED='FAILED'
@dataclass
class CapabilitySpec:
    id:str; toolset:str; loader:Callable[[],Any]|None=None; unloader:Callable[[Any],None]|None=None; probe:Callable[[],bool]|None=None; permissions:frozenset[str]=field(default_factory=frozenset); execution_class:str='local'; backend:Any=None; state:CapabilityState=CapabilityState.CONTRACT_ONLY
class CapabilityRegistry:
    def __init__(self): self._items={}
    def register(self,spec:CapabilitySpec): self._items[spec.id]=spec; return spec
    def probe(self,cid:str):
        s=self._items[cid]
        try: s.state=CapabilityState.AVAILABLE if (s.probe() if s.probe else s.loader is not None or s.backend is not None) else CapabilityState.ABSENT
        except Exception: s.state=CapabilityState.FAILED
        return s.state
    def load(self,cid:str):
        s=self._items[cid]
        if s.state in (CapabilityState.CONTRACT_ONLY,CapabilityState.ABSENT): self.probe(cid)
        if s.state not in (CapabilityState.AVAILABLE,CapabilityState.READY,CapabilityState.VERIFIED,CapabilityState.DEGRADED): raise RuntimeError(f'{cid} unavailable: {s.state}')
        if s.backend is None and s.loader: s.backend=s.loader()
        s.state=CapabilityState.READY; return s.backend
    def unload(self,cid:str):
        s=self._items[cid]
        if s.backend is not None and s.unloader: s.unloader(s.backend)
        s.backend=None; s.state=CapabilityState.AVAILABLE if s.loader else CapabilityState.CONTRACT_ONLY
    def status(self,cid:str): return self._items[cid].state
    def mark_verified(self,cid:str): self._items[cid].state=CapabilityState.VERIFIED
