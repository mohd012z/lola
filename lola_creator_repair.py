"""P31 deterministic creator repair planner.

Repairs presentation/layout risk only. It never rewrites the semantic content
of SOURCE or DERIVED blocks, so repair cannot silently change evidence.
"""
from __future__ import annotations
from copy import deepcopy
from dataclasses import dataclass
from lola_artifact_ir import ArtifactIR,ArtifactBlock
from lola_layout_preflight import preflight,split_long_text

@dataclass(frozen=True)
class RepairAction:
    code:str; block_id:str; detail:str

@dataclass
class RepairResult:
    artifact:ArtifactIR
    actions:list[RepairAction]

_LIMITS={"pptx":850,"pdf":3200,"docx":12000,"html":30000}

def repair_layout(a:ArtifactIR,target:str)->RepairResult:
    target=target.lower().lstrip(".");report=preflight(a,target)
    if not report.risks:return RepairResult(deepcopy(a),[])
    risk_ids={r.block_id for r in report.risks if r.code in {
        "SLIDE_CROWDING_RISK","SLIDE_OVERFLOW_RISK","PDF_PAGE_OVERFLOW_RISK",
        "LONG_SECTION_RISK","LARGE_DOM_BLOCK_RISK"}}
    limit=_LIMITS.get(target)
    if not limit:return RepairResult(deepcopy(a),[])
    blocks=[];actions=[]
    for b in a.blocks:
        if b.id not in risk_ids or not isinstance(b.content,str):
            blocks.append(deepcopy(b));continue
        chunks=split_long_text(b.content,limit)
        for i,ch in enumerate(chunks,1):
            nb=deepcopy(b)
            nb.id=f"{b.id}-part-{i}"
            nb.kind=f"{b.kind} ({i}/{len(chunks)})" if len(chunks)>1 else b.kind
            nb.content=ch
            # origin, evidence, confidence and metadata are deliberately unchanged.
            blocks.append(nb)
        actions.append(RepairAction("SPLIT_BLOCK",b.id,f"split into {len(chunks)} blocks; provenance preserved"))
    out=ArtifactIR(a.title,a.artifact_type,blocks,deepcopy(a.metadata));out.validate()
    return RepairResult(out,actions)
