"""H13: parity checklist infrastructure. Actual runtime checks are executed in the later verification phase."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Callable

H_STAGES={
"H1":"workspace/files/previews","H2":"terminal/process/code","H3":"web/search/browser","H4":"memory/sessions/skills",
"H5":"tasks/clarify/delegation","H6":"scheduler","H7":"MCP/connectors/providers","H8":"vision/voice/image/video",
"H9":"device/desktop bridge","H10":"messaging/integrations","H11":"mobile AUTO UI","H12":"COOL_CPU/RAM","H13":"verification/parity"
}
@dataclass(frozen=True)
class CheckResult:
    stage:str; ok:bool; detail:str
class ParityChecklist:
    def __init__(self): self.results:dict[str,CheckResult]={}
    def record(self,stage:str,ok:bool,detail:str=""):
        if stage not in H_STAGES: raise KeyError(stage)
        self.results[stage]=CheckResult(stage,ok,detail)
    def missing(self)->list[str]: return [s for s in H_STAGES if s not in self.results]
    def complete(self)->bool: return not self.missing() and all(x.ok for x in self.results.values())
    def markdown(self)->str:
        rows=["# Hermes Mobile Parity Verification","", "| Stage | Scope | Result | Detail |","|---|---|---|---|"]
        for s,scope in H_STAGES.items():
            r=self.results.get(s); state="⬜ NOT CHECKED" if not r else ("🟢 PASS" if r.ok else "🔴 FAIL")
            rows.append(f"| {s} | {scope} | {state} | {'' if not r else r.detail} |")
        return "\n".join(rows)+"\n"
