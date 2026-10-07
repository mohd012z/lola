"""LOLA Artifact IR and provenance-preserving Creator foundation.

ArtifactIR is format-neutral. Renderers consume it later; creator planning here
does not pretend generated prose is present in source documents.
"""
from __future__ import annotations
from dataclasses import dataclass, field, asdict
from enum import Enum
from typing import Iterable
import hashlib, json

class Origin(str, Enum):
    SOURCE="SOURCE"
    DERIVED="DERIVED"
    GENERATED="GENERATED"

@dataclass(frozen=True)
class EvidenceRef:
    node_id: str
    source: str
    location: str=""

@dataclass
class ArtifactBlock:
    id: str
    kind: str
    content: object
    origin: Origin
    evidence: list[EvidenceRef]=field(default_factory=list)
    confidence: float=1.0
    metadata: dict=field(default_factory=dict)

    def validate(self):
        if self.origin == Origin.SOURCE and not self.evidence:
            raise ValueError("SOURCE block requires evidence")
        if self.origin == Origin.GENERATED and self.evidence:
            raise ValueError("GENERATED block cannot masquerade as source-backed evidence")
        if not 0.0 <= self.confidence <= 1.0:
            raise ValueError("confidence must be between 0 and 1")

@dataclass
class ArtifactIR:
    title: str
    artifact_type: str
    blocks: list[ArtifactBlock]
    metadata: dict=field(default_factory=dict)

    def validate(self):
        if not self.title.strip(): raise ValueError("artifact title required")
        for b in self.blocks: b.validate()
        return self

    def to_dict(self):
        return {
            "title":self.title,"artifact_type":self.artifact_type,
            "blocks":[{**asdict(b),"origin":b.origin.value} for b in self.blocks],
            "metadata":self.metadata,
        }

def _id(kind: str, content: object, ordinal: int) -> str:
    raw=json.dumps([kind,content,ordinal],sort_keys=True,default=str).encode()
    return "art_"+hashlib.sha256(raw).hexdigest()[:16]

class CreatorEngine:
    """Build format-neutral artifacts from explicit source/derived/generated inputs."""

    def create(self, title: str, artifact_type: str, *,
               source_blocks: Iterable[tuple[str,object,EvidenceRef]]=(),
               derived_blocks: Iterable[tuple[str,object,list[EvidenceRef],float]]=(),
               generated_blocks: Iterable[tuple[str,object,float]]=()) -> ArtifactIR:
        blocks=[]; n=0
        for kind,content,evidence in source_blocks:
            blocks.append(ArtifactBlock(_id(kind,content,n),kind,content,Origin.SOURCE,[evidence],1.0)); n+=1
        for kind,content,evidence,confidence in derived_blocks:
            blocks.append(ArtifactBlock(_id(kind,content,n),kind,content,Origin.DERIVED,list(evidence),confidence)); n+=1
        for kind,content,confidence in generated_blocks:
            blocks.append(ArtifactBlock(_id(kind,content,n),kind,content,Origin.GENERATED,[],confidence)); n+=1
        return ArtifactIR(title,artifact_type,blocks,{"schema":"lola.artifact.v1"}).validate()

def save_artifact(artifact: ArtifactIR, path: str) -> str:
    artifact.validate()
    with open(path,"w",encoding="utf-8") as f:
        json.dump(artifact.to_dict(),f,ensure_ascii=False,indent=2)
    return path
