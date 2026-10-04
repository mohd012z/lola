from __future__ import annotations
import json,uuid
from dataclasses import dataclass
from lola_v2_store import V2Store
@dataclass(frozen=True)
class WorkSession:
    id:str; workspace_id:str|None; capabilities:frozenset[str]; allow_offload:bool; version:int
class SessionStore:
    def __init__(self,store:V2Store): self.store=store
    def create(self,workspace_id=None,capabilities=(),allow_offload=False):
        sid=uuid.uuid4().hex; payload={'workspace_id':workspace_id,'capabilities':sorted(capabilities),'allow_offload':bool(allow_offload)}; v=self.store.put_session(sid,payload,0); return WorkSession(sid,workspace_id,frozenset(capabilities),bool(allow_offload),v)
    def load(self,sid):
        r=self.store.get_session(sid)
        if not r:return None
        p=r['payload']; return WorkSession(sid,p.get('workspace_id'),frozenset(p.get('capabilities',())),bool(p.get('allow_offload')),r['version'])
