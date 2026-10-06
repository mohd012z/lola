"""CIR v0.1 — deterministic typed cognitive intermediate representation."""
from __future__ import annotations
from dataclasses import dataclass, field
from typing import Mapping, Sequence

_EPISTEMIC = frozenset({"OBSERVED","RECOGNIZED","INFERRED","HYPOTHESIZED","VALIDATED"})

@dataclass(frozen=True, order=True)
class Entity:
    entity_id: str
    kind: str
    function: str = ""

@dataclass(frozen=True, order=True)
class Observation:
    observation_id: str
    entity_id: str
    attribute: str
    value: str
    evidence_id: str
    epistemic_state: str = "OBSERVED"
    def __post_init__(self) -> None:
        if self.epistemic_state not in _EPISTEMIC:
            raise ValueError("invalid epistemic_state")
        if not self.evidence_id:
            raise ValueError("observation requires evidence_id")

@dataclass(frozen=True)
class CognitiveIR:
    goal: str
    entities: Sequence[Entity] = ()
    observations: Sequence[Observation] = ()
    unknowns: Sequence[str] = ()
    constraints: Mapping[str, str] = field(default_factory=dict)
    def normalized(self) -> "CognitiveIR":
        return CognitiveIR(
            goal=self.goal.strip(),
            entities=tuple(sorted(set(self.entities))),
            observations=tuple(sorted(set(self.observations))),
            unknowns=tuple(sorted({str(x) for x in self.unknowns if str(x)})),
            constraints=dict(sorted((str(k), str(v)) for k,v in self.constraints.items())),
        )
