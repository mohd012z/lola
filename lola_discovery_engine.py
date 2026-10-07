"""Evidence-bounded discovery over LOLA WorkspaceIR.

This module discovers useful workspace signals without promoting inference to
source fact. Every output declares epistemic kind, evidence nodes and confidence.
"""
from __future__ import annotations
from dataclasses import dataclass, asdict
from collections import Counter, defaultdict
import re
from typing import Iterable

from lola_workspace_compiler import WorkspaceIR

@dataclass(frozen=True)
class Insight:
    kind: str                 # OBSERVED | DERIVED | HYPOTHESIS
    category: str             # GAP | CONTRADICTION | PATTERN | OPPORTUNITY
    subject: str
    statement: str
    evidence: tuple[str, ...]
    confidence: float
    requires_validation: bool

@dataclass
class DiscoveryReport:
    insights: list[Insight]
    evidence_coverage: float
    unresolved_count: int

    def to_dict(self):
        return {
            "insights":[asdict(x) for x in self.insights],
            "evidence_coverage":self.evidence_coverage,
            "unresolved_count":self.unresolved_count,
        }

_REF = re.compile(r"\b(?:page|drawing|figure|fig\.?|sheet|section|sec\.?|table)\s*#?([A-Za-z0-9_.-]+)",re.I)
_WORD = re.compile(r"[A-Za-z][A-Za-z0-9_-]{2,}")

def _node_map(ws: WorkspaceIR):
    return {n.id:n for d in ws.documents for n in d.nodes}

def _text(node):
    return " | ".join(map(str,node.content)) if isinstance(node.content,list) else str(node.content)

def _existing_conflicts(ws: WorkspaceIR) -> list[Insight]:
    return [Insight("OBSERVED","CONTRADICTION",d.subject,d.detail,tuple(d.evidence),
                    d.confidence,True)
            for d in ws.discoveries if d.kind=="CONFLICT"]

def _reference_gaps(ws: WorkspaceIR) -> list[Insight]:
    nodes=_node_map(ws); all_text="\n".join(_text(n) for n in nodes.values()).lower(); out=[]
    for n in nodes.values():
        for m in _REF.finditer(_text(n)):
            label=m.group(0).strip()
            # Conservative: only flag when the literal reference occurs once in
            # the workspace (the citing occurrence itself). It is a candidate gap.
            if all_text.count(label.lower())==1:
                out.append(Insight("HYPOTHESIS","GAP",label,
                    f"Reference '{label}' is cited but no second matching occurrence was found in the compiled workspace.",
                    (n.id,),0.55,True))
    return out

def _repeated_patterns(ws: WorkspaceIR, minimum_sources: int=2) -> list[Insight]:
    nodes=_node_map(ws); per_token=defaultdict(lambda:{"sources":set(),"nodes":[]})
    stop={"THE","AND","FOR","WITH","FROM","THIS","THAT","ACTIVE","INACTIVE","OPEN","CLOSED"}
    for n in nodes.values():
        source=n.provenance.source
        tokens={w.upper() for w in _WORD.findall(_text(n)) if w.upper() not in stop}
        for token in tokens:
            per_token[token]["sources"].add(source); per_token[token]["nodes"].append(n.id)
    out=[]
    for token,data in per_token.items():
        if len(data["sources"])>=minimum_sources:
            out.append(Insight("DERIVED","PATTERN",token,
                f"'{token}' recurs across {len(data['sources'])} source files.",
                tuple(dict.fromkeys(data["nodes"])),0.70,True))
    return sorted(out,key=lambda x:(-len(x.evidence),x.subject))

def _opportunities(ws: WorkspaceIR) -> list[Insight]:
    # Opportunities are intentionally hypotheses, not recommendations presented
    # as source-backed requirements.
    by_entity={e.canonical:e for e in ws.entities.values()}
    out=[]
    for name,e in by_entity.items():
        sources={_node_map(ws)[nid].provenance.source for nid in e.mentions}
        if len(sources)>=3:
            out.append(Insight("HYPOTHESIS","OPPORTUNITY",name,
                f"'{name}' spans {len(sources)} files; a consolidated evidence view may reduce cross-document lookup effort.",
                tuple(e.mentions),0.60,True))
    return out

def discover(ws: WorkspaceIR) -> DiscoveryReport:
    insights=_existing_conflicts(ws)+_reference_gaps(ws)+_repeated_patterns(ws)+_opportunities(ws)
    # Deduplicate stable semantic identity while retaining first evidence-bounded result.
    unique=[]; seen=set()
    for x in insights:
        key=(x.kind,x.category,x.subject,x.statement)
        if key not in seen: seen.add(key); unique.append(x)
    total=len(unique)
    evidenced=sum(bool(x.evidence) for x in unique)
    return DiscoveryReport(unique, evidenced/total if total else 1.0,
                           sum(x.requires_validation for x in unique))
