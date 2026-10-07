"""P30 layout preflight for ArtifactIR before native rendering.

Conservative deterministic risk detector. It does not replace pixel rendering;
it catches predictable overflow/crowding before a renderer is invoked.
"""
from __future__ import annotations
from dataclasses import dataclass,field
from lola_artifact_ir import ArtifactIR

@dataclass(frozen=True)
class LayoutRisk:
    severity:str; code:str; block_id:str; message:str

@dataclass
class LayoutReport:
    risks:list[LayoutRisk]=field(default_factory=list)
    @property
    def green(self):return not any(r.severity=="ERROR" for r in self.risks)

def _size(content):
    if isinstance(content,dict):return sum(len(str(k))+len(str(v)) for k,v in content.items())
    if isinstance(content,list):return sum(len(str(v)) for v in content)
    return len(str(content))

def preflight(a:ArtifactIR,target:str)->LayoutReport:
    a.validate();target=target.lower().lstrip(".");risks=[]
    for b in a.blocks:
        n=_size(b.content)
        if target=="pptx":
            if n>1800:risks.append(LayoutRisk("ERROR","SLIDE_OVERFLOW_RISK",b.id,f"{n} characters exceed slide-safe budget"))
            elif n>900:risks.append(LayoutRisk("WARNING","SLIDE_CROWDING_RISK",b.id,f"{n} characters may crowd slide"))
        elif target=="xlsx":
            if isinstance(b.content,list) and len(b.content)>10000:
                risks.append(LayoutRisk("WARNING","LARGE_TABLE_RISK",b.id,"large list may require pagination/filtering"))
            if n>32767:risks.append(LayoutRisk("ERROR","CELL_TEXT_LIMIT_RISK",b.id,"content exceeds Excel cell text limit"))
        elif target=="docx":
            if n>20000:risks.append(LayoutRisk("WARNING","LONG_SECTION_RISK",b.id,"section should be split for readability"))
        elif target=="pdf":
            if n>3500:risks.append(LayoutRisk("ERROR","PDF_PAGE_OVERFLOW_RISK",b.id,"single-block page budget exceeded"))
        elif target=="html":
            if n>50000:risks.append(LayoutRisk("WARNING","LARGE_DOM_BLOCK_RISK",b.id,"very large block may hurt mobile rendering"))
        else:risks.append(LayoutRisk("ERROR","UNKNOWN_TARGET",b.id,target));break
    return LayoutReport(risks)

def split_long_text(text:str,limit:int)->list[str]:
    text=str(text)
    if limit<1:raise ValueError("limit must be positive")
    out=[]
    while len(text)>limit:
        cut=text.rfind(" ",0,limit+1)
        if cut<limit//2:cut=limit
        out.append(text[:cut].strip());text=text[cut:].strip()
    if text:out.append(text)
    return out
