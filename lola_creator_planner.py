"""P28 evidence-first creator planner/orchestrator."""
from __future__ import annotations
from dataclasses import dataclass
from lola_artifact_ir import CreatorEngine,EvidenceRef,ArtifactIR
from lola_discovery_engine import DiscoveryReport
from lola_workspace_compiler import WorkspaceIR

@dataclass(frozen=True)
class CreatorRequest:
    title:str; artifact_type:str; goal:str
    include_discoveries:bool=True

def plan_artifact(req:CreatorRequest,ws:WorkspaceIR,report:DiscoveryReport|None=None)->ArtifactIR:
    nodes={n.id:n for d in ws.documents for n in d.nodes}
    source=[];derived=[];generated=[]
    # Goal is user instruction, not a source fact.
    generated.append(("Goal",req.goal,1.0))
    # Cross-file discoveries retain their epistemic boundary as derived content.
    if req.include_discoveries and report:
        for i in report.insights:
            refs=[]
            for nid in i.evidence:
                n=nodes.get(nid)
                if n:refs.append(EvidenceRef(nid,n.provenance.source,n.provenance.location))
            derived.append((f"{i.category}: {i.subject}",i.statement,refs,i.confidence))
    # Compact source appendix provides traceable workspace inventory.
    for d in ws.documents:
        if d.nodes:
            n=d.nodes[0]
            source.append(("Source",f"{d.source} ({d.family})",EvidenceRef(n.id,n.provenance.source,n.provenance.location)))
    return CreatorEngine().create(req.title,req.artifact_type,
        source_blocks=source,derived_blocks=derived,generated_blocks=generated)
