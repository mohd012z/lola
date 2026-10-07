"""P24 Creator critic: structural, provenance, completeness and rendered-file checks."""
from __future__ import annotations
from dataclasses import dataclass,field
from pathlib import Path
from lola_artifact_ir import ArtifactIR,Origin

@dataclass(frozen=True)
class Finding:
    severity:str; code:str; message:str; block_id:str=""

@dataclass
class CriticReport:
    findings:list[Finding]=field(default_factory=list)
    @property
    def green(self):return not any(x.severity=="ERROR" for x in self.findings)

def inspect_artifact(a:ArtifactIR)->CriticReport:
    out=[]
    try:a.validate()
    except Exception as e:return CriticReport([Finding("ERROR","INVALID_ARTIFACT",str(e))])
    if not a.blocks:out.append(Finding("ERROR","EMPTY_ARTIFACT","artifact has no blocks"))
    ids=set()
    for b in a.blocks:
        if b.id in ids:out.append(Finding("ERROR","DUPLICATE_ID",b.id,b.id))
        ids.add(b.id)
        if not str(b.content).strip():out.append(Finding("ERROR","EMPTY_CONTENT","block content is empty",b.id))
        if b.origin==Origin.DERIVED and not b.evidence:
            out.append(Finding("ERROR","DERIVED_NO_EVIDENCE","derived block requires evidence",b.id))
        if b.origin==Origin.GENERATED and b.confidence>=1:
            out.append(Finding("WARNING","GENERATED_CERTAINTY","generated content claims certainty",b.id))
    return CriticReport(out)

def inspect_render(path)->CriticReport:
    p=Path(path);out=[]
    if not p.exists():return CriticReport([Finding("ERROR","MISSING_OUTPUT",str(p))])
    if p.stat().st_size==0:out.append(Finding("ERROR","EMPTY_OUTPUT",str(p)))
    sig=p.read_bytes()[:8]
    ext=p.suffix.lower()
    if ext in {".docx",".xlsx",".pptx"} and not sig.startswith(b"PK"):
        out.append(Finding("ERROR","BAD_OFFICE_CONTAINER","OOXML output is not ZIP container"))
    if ext==".pdf" and not sig.startswith(b"%PDF"):
        out.append(Finding("ERROR","BAD_PDF","PDF signature missing"))
    if ext==".html" and b"<html" not in p.read_bytes()[:2048].lower():
        out.append(Finding("ERROR","BAD_HTML","HTML root missing"))
    return CriticReport(out)
