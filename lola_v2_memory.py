from __future__ import annotations
import json,uuid
from collections import OrderedDict
from lola_v2_store import V2Store
class MemoryStore:
    def __init__(self,store:V2Store,warm_limit:int=32): self.store=store; self.warm_limit=warm_limit; self.warm=OrderedDict()
    def remember(self,session_id:str,content:str,metadata=None):
        mid=uuid.uuid4().hex; self.store.execute('INSERT INTO memory_items(id,session_id,content,metadata) VALUES(?,?,?,?)',(mid,session_id,content,json.dumps(metadata or {}))); self.warm[mid]=content
        while len(self.warm)>self.warm_limit:self.warm.popitem(last=False)
        return mid
    def search(self,session_id:str,term:str,limit:int=10): return self.store.query_all('SELECT id,content,metadata FROM memory_items WHERE session_id=? AND content LIKE ? ORDER BY created_at DESC LIMIT ?',(session_id,f'%{term}%',limit))
