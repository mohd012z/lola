"""H8-H9: provider-backed media and permission-scoped device/computer use."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Protocol,Any

class MediaBackend(Protocol):
    def call(self,kind:str,operation:str,payload:dict[str,Any])->Any: ...
class MediaService:
    def __init__(self,backend:MediaBackend|None=None): self.backend=backend
    def call(self,kind:str,operation:str,payload:dict[str,Any],grants:set[str])->Any:
        permission={"vision":"media.read","voice":"microphone.use","image":"media.generate","video":"media.generate"}.get(kind)
        if not permission: raise ValueError("unsupported media kind")
        if permission not in grants: raise PermissionError(f"{permission} required")
        if not self.backend: raise RuntimeError("media backend unavailable")
        return self.backend.call(kind,operation,payload)

class DeviceBackend(Protocol):
    def perform(self,op:str,payload:dict[str,Any])->Any: ...
class DeviceBridge:
    OBSERVE={"observe","snapshot","read_ui"}
    ACT={"open","focus","select","scroll","type","back"}
    HIGH={"send","publish","delete","install","purchase","system_change"}
    def __init__(self,backend:DeviceBackend|None=None,platform:str="android"):
        self.backend=backend; self.platform=platform
    def perform(self,op:str,payload:dict[str,Any],grants:set[str],approved:bool=False)->Any:
        base="device.control" if self.platform=="android" else "desktop.control"
        if base not in grants: raise PermissionError(f"{base} required")
        if op in self.HIGH:
            if "device.high_impact" not in grants or not approved: raise PermissionError("explicit high-impact approval required")
        elif op not in self.OBSERVE|self.ACT: raise PermissionError("operation blocked")
        if not self.backend: raise RuntimeError("device backend unavailable")
        return self.backend.perform(op,payload)
