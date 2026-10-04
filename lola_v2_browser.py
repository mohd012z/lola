from __future__ import annotations
import time,uuid
class BrowserManager:
    def __init__(self,factory,ttl=120): self.factory=factory; self.ttl=ttl; self.sessions={}
    def open(self,budget):
        if budget.browser_sessions<1: raise RuntimeError('browser disabled by budget')
        self.expire(); sid=uuid.uuid4().hex; self.sessions[sid]=(self.factory(),time.monotonic()); return sid
    def get(self,sid):
        b,_=self.sessions[sid]; self.sessions[sid]=(b,time.monotonic()); return b
    def close(self,sid):
        item=self.sessions.pop(sid,None)
        if item and hasattr(item[0],'close'): item[0].close()
    def expire(self):
        now=time.monotonic()
        for sid,(_,t) in list(self.sessions.items()):
            if now-t>=self.ttl:self.close(sid)
    def pressure_close(self):
        for sid in list(self.sessions):self.close(sid)
