from __future__ import annotations
from dataclasses import dataclass
@dataclass(frozen=True)
class Check: capability:str; state:str; detail:str=''
class VerificationMatrix:
    def __init__(self):self.checks={}
    def record(self,capability,state,detail=''):
        if state not in ('GREEN','YELLOW','RED'):raise ValueError(state)
        self.checks[capability]=Check(capability,state,detail)
    def green(self):return bool(self.checks) and all(c.state=='GREEN' for c in self.checks.values())
