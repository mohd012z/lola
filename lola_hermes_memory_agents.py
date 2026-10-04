"""H4-H5: compact memory/session/skills/task/delegation services."""
from __future__ import annotations
from dataclasses import dataclass,field
from time import time
from typing import Callable,Any
import uuid

@dataclass(frozen=True)
class MemoryItem:
    id:str; text:str; provenance:str; confidence:float; created:float

class MemoryService:
    def __init__(self): self.items:dict[str,MemoryItem]={}
    def save(self,text:str,provenance:str,confidence:float=0.5)->MemoryItem:
        if not provenance: raise ValueError("provenance required")
        m=MemoryItem(uuid.uuid4().hex,text,provenance,max(0,min(1,confidence)),time()); self.items[m.id]=m; return m
    def search(self,q:str,limit:int=20)->list[MemoryItem]:
        terms=q.casefold().split(); scored=[]
        for m in self.items.values():
            s=sum(t in m.text.casefold() for t in terms)
            if s: scored.append((s,m.created,m))
        return [x[2] for x in sorted(scored,reverse=True)[:limit]]

@dataclass(frozen=True)
class Skill:
    id:str; title:str; steps:tuple[str,...]; required_caps:tuple[str,...]=()
class SkillRegistry:
    def __init__(self): self.skills:dict[str,Skill]={}; self.enabled:set[str]=set()
    def add(self,s:Skill):
        if s.id in self.skills: raise ValueError("duplicate skill")
        self.skills[s.id]=s
    def enable(self,sid:str):
        if sid not in self.skills: raise KeyError(sid)
        self.enabled.add(sid) # enabling never grants capabilities

@dataclass
class Task:
    id:str; title:str; state:str="todo"; parent:str|None=None; evidence:list[str]=field(default_factory=list)
class TaskGraph:
    def __init__(self): self.tasks:dict[str,Task]={}
    def add(self,title:str,parent:str|None=None)->Task:
        t=Task(uuid.uuid4().hex,title,parent=parent); self.tasks[t.id]=t; return t
    def update(self,tid:str,state:str):
        if state not in {"todo","running","blocked","done","cancelled","failed"}: raise ValueError(state)
        self.tasks[tid].state=state

class AgentDispatcher:
    def __init__(self,max_parallel:int=2): self.max_parallel=max(1,max_parallel); self.active:set[str]=set()
    def delegate(self,fn:Callable[...,Any],*,parent_caps:set[str],delegated_caps:set[str],kwargs:dict[str,Any]|None=None)->Any:
        if "agent.delegate" not in parent_caps: raise PermissionError("agent.delegate required")
        if not delegated_caps <= parent_caps: raise PermissionError("cannot delegate unowned capability")
        if len(self.active)>=self.max_parallel: raise RuntimeError("agent budget exhausted")
        aid=uuid.uuid4().hex; self.active.add(aid)
        try: return fn(grants=set(delegated_caps),**(kwargs or {}))
        finally: self.active.discard(aid)
