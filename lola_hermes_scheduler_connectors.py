"""H6-H7: bounded scheduler + connector/MCP/provider abstractions."""
from __future__ import annotations
from dataclasses import dataclass,field
from typing import Protocol,Any,Callable
import uuid,time

@dataclass
class Job:
    id:str; name:str; payload:dict[str,Any]; enabled:bool=True; recursive_depth:int=0; last_run:float|None=None
class Scheduler:
    def __init__(self): self.jobs:dict[str,Job]={}
    def create(self,name:str,payload:dict[str,Any],grants:set[str],recursive_depth:int=0)->Job:
        if "schedule.manage" not in grants: raise PermissionError("schedule.manage required")
        if recursive_depth>0: raise PermissionError("scheduled jobs cannot recursively schedule")
        j=Job(uuid.uuid4().hex,name,dict(payload)); self.jobs[j.id]=j; return j
    def set_enabled(self,jid:str,enabled:bool,grants:set[str]):
        if "schedule.manage" not in grants: raise PermissionError("schedule.manage required")
        self.jobs[jid].enabled=enabled
    def remove(self,jid:str,grants:set[str]):
        if "schedule.manage" not in grants: raise PermissionError("schedule.manage required")
        self.jobs.pop(jid,None)
    def run(self,jid:str,runner:Callable[[dict[str,Any]],Any],grants:set[str])->Any:
        if "schedule.manage" not in grants: raise PermissionError("schedule.manage required")
        j=self.jobs[jid]
        if not j.enabled: raise RuntimeError("job paused")
        j.last_run=time.time(); return runner(dict(j.payload))

class Connector(Protocol):
    id:str
    def capabilities(self)->set[str]: ...
    def call(self,verb:str,payload:dict[str,Any])->Any: ...
class ConnectorBus:
    def __init__(self): self.items:dict[str,Connector]={}
    def register(self,c:Connector):
        if c.id in self.items: raise ValueError("duplicate connector")
        self.items[c.id]=c
    def call(self,cid:str,verb:str,payload:dict[str,Any],grants:set[str])->Any:
        if "connector.use" not in grants: raise PermissionError("connector.use required")
        c=self.items[cid]
        if verb not in c.capabilities(): raise PermissionError("unsupported connector verb")
        return c.call(verb,payload)

@dataclass(frozen=True)
class MCPTool:
    name:str; description:str; input_schema:dict[str,Any]
class MCPClient:
    def __init__(self,bus:ConnectorBus): self.bus=bus
    def discover(self,cid:str,grants:set[str])->list[MCPTool]:
        raw=self.bus.call(cid,"tools/list",{},grants)
        return [MCPTool(x["name"],x.get("description",""),x.get("inputSchema",{})) for x in raw]
    def invoke(self,cid:str,name:str,args:dict[str,Any],grants:set[str])->Any:
        return self.bus.call(cid,"tools/call",{"name":name,"arguments":args},grants)

@dataclass
class ProviderConfig:
    id:str; model:str; enabled:bool=True; metadata:dict[str,str]=field(default_factory=dict)
class ProviderManager:
    def __init__(self): self.providers:dict[str,ProviderConfig]={}
    def configure(self,cfg:ProviderConfig): self.providers[cfg.id]=cfg # secrets stay in secure external store
