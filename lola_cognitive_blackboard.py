"""Typed active workspace. Operators exchange facts here rather than recursively calling each other."""
from __future__ import annotations
from dataclasses import dataclass, field

@dataclass
class Blackboard:
    goal: str
    known: dict[str,str] = field(default_factory=dict)
    unknowns: set[str] = field(default_factory=set)
    hypotheses: list[str] = field(default_factory=list)
    evidence_ids: set[str] = field(default_factory=set)
    contradictions: set[str] = field(default_factory=set)
    trace: list[str] = field(default_factory=list)
    def record(self, event:str) -> None:
        self.trace.append(str(event))
    def snapshot(self) -> dict:
        return {
            "goal": self.goal,
            "known": dict(sorted(self.known.items())),
            "unknowns": sorted(self.unknowns),
            "hypotheses": list(self.hypotheses),
            "evidence_ids": sorted(self.evidence_ids),
            "contradictions": sorted(self.contradictions),
            "trace": list(self.trace),
        }
