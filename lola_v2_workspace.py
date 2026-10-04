from __future__ import annotations
import hashlib, os
from dataclasses import dataclass
from pathlib import Path
from lola_v2_store import V2Store

@dataclass(frozen=True)
class ScanResult:
    workspace_id:str; generation:int; changed:tuple[str,...]; deleted:tuple[str,...]; unchanged:tuple[str,...]

def stream_digest(path:str, chunk_bytes:int=262144)->str:
    h=hashlib.sha256()
    with open(path,'rb') as f:
        for block in iter(lambda:f.read(chunk_bytes),b''): h.update(block)
    return h.hexdigest()

class WorkspaceRegistry:
    def __init__(self, store:V2Store): self.store=store
    def import_source(self, workspace_id:str, root:str)->ScanResult:
        root=str(Path(root).resolve())
        row=self.store.query_one('SELECT generation FROM workspaces WHERE id=?',(workspace_id,))
        if not row: self.store.execute('INSERT INTO workspaces(id,root,generation,version) VALUES(?,?,0,0)',(workspace_id,root))
        return self.scan_delta(workspace_id,root)
    def scan_delta(self, workspace_id:str, root:str)->ScanResult:
        root=Path(root); old={r['path']:r for r in self.store.query_all('SELECT path,size,mtime_ns,digest FROM files WHERE workspace_id=?',(workspace_id,))}
        meta={}
        for p in root.rglob('*'):
            if p.is_file():
                s=p.stat(); meta[str(p.relative_to(root))]=(s.st_size,s.st_mtime_ns,p)
        changed=[]; unchanged=[]
        for rel,(size,mtime,p) in meta.items():
            prev=old.get(rel)
            if prev and prev['size']==size and prev['mtime_ns']==mtime: unchanged.append(rel)
            else: changed.append(rel)
        deleted=sorted(set(old)-set(meta)); changed.sort(); unchanged.sort()
        cur=self.store.query_one('SELECT generation FROM workspaces WHERE id=?',(workspace_id,)); generation=int(cur['generation'])+1
        with self.store.transaction():
            for rel in deleted: self.store.execute('DELETE FROM files WHERE workspace_id=? AND path=?',(workspace_id,rel)); self.store.execute('DELETE FROM chunks WHERE workspace_id=? AND file_id=?',(workspace_id,rel))
            for rel in changed:
                size,mtime,p=meta[rel]; digest=stream_digest(str(p))
                self.store.execute('INSERT OR REPLACE INTO files(workspace_id,path,size,mtime_ns,digest,generation) VALUES(?,?,?,?,?,?)',(workspace_id,rel,size,mtime,digest,generation))
            self.store.execute('UPDATE workspaces SET generation=?,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?',(generation,workspace_id))
        return ScanResult(workspace_id,generation,tuple(changed),tuple(deleted),tuple(unchanged))
