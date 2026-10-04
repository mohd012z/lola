from __future__ import annotations
from dataclasses import dataclass
from lola_v2_store import V2Store

@dataclass(frozen=True)
class EvidenceRef:
    workspace_id:str; file_id:str; ordinal:int; content:str; digest:str
@dataclass(frozen=True)
class EvidencePack:
    query:str; items:tuple[EvidenceRef,...]; total_bytes:int
class WorkspaceRetriever:
    def __init__(self,store:V2Store): self.store=store
    def retrieve(self,workspace_id:str,query:str,limit:int=8,byte_budget:int=32768)->EvidencePack:
        out=[]; used=0
        for r in self.store.search_chunks(workspace_id,query,limit):
            raw=r['content'].encode('utf-8'); remain=byte_budget-used
            if remain<=0: break
            text=raw[:remain].decode('utf-8','ignore'); d=self.store.query_one('SELECT digest FROM chunks WHERE workspace_id=? AND file_id=? AND ordinal=?',(workspace_id,r['file_id'],r['ordinal']))
            out.append(EvidenceRef(workspace_id,r['file_id'],int(r['ordinal']),text,d['digest'] if d else '')); used+=len(text.encode())
        return EvidencePack(query,tuple(out),used)
