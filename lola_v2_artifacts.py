from __future__ import annotations
import json,uuid
from lola_v2_store import V2Store,VersionConflict
class ArtifactStore:
    def __init__(self,store:V2Store):self.store=store;self.staged={}
    def stage(self,artifact_id,content,expected_version=0,metadata=None): self.staged[artifact_id]=(content,expected_version,metadata or {});return artifact_id
    def commit(self,artifact_id):
        content,expected,meta=self.staged[artifact_id]
        with self.store.transaction():
            row=self.store.query_one('SELECT version FROM artifacts WHERE id=?',(artifact_id,)); cur=int(row['version']) if row else 0
            if cur!=expected:raise VersionConflict(artifact_id)
            new=cur+1
            if row:self.store.execute('UPDATE artifacts SET content=?,metadata=?,version=? WHERE id=?',(content,json.dumps(meta),new,artifact_id))
            else:self.store.execute('INSERT INTO artifacts(id,content,metadata,version) VALUES(?,?,?,?)',(artifact_id,content,json.dumps(meta),new))
        self.staged.pop(artifact_id,None);return new
    def rollback(self,artifact_id):self.staged.pop(artifact_id,None)
