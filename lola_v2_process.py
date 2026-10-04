from __future__ import annotations
import subprocess,uuid
class ProcessRegistry:
    def __init__(self,allowed=()): self.allowed=set(allowed); self.active={}
    def run(self,argv,timeout=30,cwd=None):
        if not argv or argv[0] not in self.allowed: raise PermissionError(argv[0] if argv else '')
        pid=uuid.uuid4().hex; p=subprocess.Popen(argv,cwd=cwd,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True); self.active[pid]=p
        try: out,err=p.communicate(timeout=timeout); return {'id':pid,'returncode':p.returncode,'stdout':out,'stderr':err}
        except subprocess.TimeoutExpired: p.kill(); out,err=p.communicate(); return {'id':pid,'returncode':-1,'stdout':out,'stderr':err,'timeout':True}
        finally:self.active.pop(pid,None)
    def cancel(self,pid):
        p=self.active.get(pid)
        if p:p.terminate();return True
        return False
