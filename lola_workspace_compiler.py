"""LOLA Workspace Compiler.

Combines provenance-bearing DocumentIR objects into a conservative cross-file
workspace graph. Exact normalized entity mentions may merge automatically;
ambiguous/fuzzy candidates remain possible matches for later validation.
"""
from __future__ import annotations
from dataclasses import dataclass, field, asdict
from pathlib import Path
from typing import Iterable
import hashlib, json, re

from lola_document_ir import DocumentIR, DocumentNode, compile_document

_ENTITY = re.compile(r"\b(?:[A-Z]{2,}[A-Z0-9_-]*|[A-Z]\d+[A-Z0-9_-]*|[A-Za-z]+\s+(?:P|K|F|PS|PLC)\d+)\b")
_WS = re.compile(r"\s+")

@dataclass
class Entity:
    id: str
    canonical: str
    aliases: set[str] = field(default_factory=set)
    mentions: list[str] = field(default_factory=list)

@dataclass(frozen=True)
class Relation:
    source: str
    predicate: str
    target: str
    evidence_node: str
    confidence: float = 1.0

@dataclass(frozen=True)
class Discovery:
    kind: str
    subject: str
    detail: str
    evidence: tuple[str, ...]
    confidence: float

@dataclass
class WorkspaceIR:
    documents: list[DocumentIR]
    entities: dict[str, Entity]
    relations: list[Relation]
    discoveries: list[Discovery]
    warnings: list[str]

    def to_dict(self):
        return {
            "documents": [d.to_dict() for d in self.documents],
            "entities": {k:{**asdict(v),"aliases":sorted(v.aliases)} for k,v in self.entities.items()},
            "relations": [asdict(r) for r in self.relations],
            "discoveries": [asdict(d) for d in self.discoveries],
            "warnings": self.warnings,
        }

def normalize_entity(text: str) -> str:
    return _WS.sub(" ", re.sub(r"[^A-Za-z0-9]+"," ",text).strip()).upper()

def _entity_id(canonical: str) -> str:
    return "ent_"+hashlib.sha256(canonical.encode()).hexdigest()[:16]

def _text(node: DocumentNode) -> str:
    if isinstance(node.content,list): return " | ".join(str(x) for x in node.content)
    return str(node.content)

def _mentions(text: str) -> set[str]:
    return {m.group(0).strip() for m in _ENTITY.finditer(text)}

def _discover_conflicts(entities: dict[str,Entity], nodes: dict[str,DocumentNode]) -> list[Discovery]:
    # Conservative first pass: detect the same entity near incompatible explicit
    # status assertions. It does not infer which source is correct.
    status_words={"OPEN","CLOSED","ACTIVE","INACTIVE","FAILED","SERVICEABLE","UNSERVICEABLE"}
    out=[]
    for ent in entities.values():
        seen={}
        for nid in ent.mentions:
            words=set(re.findall(r"\b[A-Z]+\b",_text(nodes[nid]).upper()))
            statuses=sorted(words & status_words)
            if statuses: seen[nid]=statuses
        flat={s for vals in seen.values() for s in vals}
        incompatible=({"OPEN","CLOSED"},{"ACTIVE","INACTIVE"},{"SERVICEABLE","UNSERVICEABLE"})
        if any(pair <= flat for pair in incompatible):
            ev=tuple(sorted(seen))
            out.append(Discovery("CONFLICT",ent.canonical,
                "Sources contain incompatible explicit status assertions; resolution required.",ev,1.0))
    return out

def compile_workspace(paths: Iterable[str | Path]) -> WorkspaceIR:
    documents=[]; warnings=[]
    for path in paths:
        try: documents.append(compile_document(path))
        except Exception as exc:
            warnings.append(f"{path}: {type(exc).__name__}: {exc}")
    nodes={n.id:n for d in documents for n in d.nodes}
    entities: dict[str,Entity]={}; relations=[]
    for node in nodes.values():
        for alias in _mentions(_text(node)):
            canonical=normalize_entity(alias)
            eid=_entity_id(canonical)
            ent=entities.setdefault(eid,Entity(eid,canonical))
            ent.aliases.add(alias)
            if node.id not in ent.mentions: ent.mentions.append(node.id)
    # Evidence-backed co-occurrence is a weak relationship, never a causal claim.
    for node in nodes.values():
        ids=sorted({_entity_id(normalize_entity(a)) for a in _mentions(_text(node))})
        for i,left in enumerate(ids):
            for right in ids[i+1:]:
                relations.append(Relation(left,"CO_OCCURS_WITH",right,node.id,0.5))
    discoveries=_discover_conflicts(entities,nodes)
    # Cross-document presence is useful evidence that an entity spans the workspace.
    for ent in entities.values():
        families={nodes[n].provenance.source for n in ent.mentions}
        if len(families)>1:
            discoveries.append(Discovery("CROSS_FILE_ENTITY",ent.canonical,
                f"Entity appears in {len(families)} source files.",tuple(ent.mentions),1.0))
    return WorkspaceIR(documents,entities,relations,discoveries,warnings)

def save_workspace(workspace: WorkspaceIR, output: str | Path) -> str:
    p=Path(output); p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(json.dumps(workspace.to_dict(),ensure_ascii=False,indent=2,default=str),encoding="utf-8")
    return str(p)
