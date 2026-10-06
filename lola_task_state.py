"""Portable TaskState — section 10 contract: what a task moving phone -> edge
carries. NOT an enormous chat transcript.

Frozen, deterministic, stdlib-only. Round-trips through plain dict/JSON so it
can cross the wire unchanged. `to_dict` output is canonical (sorted keys,
frozensets as sorted lists) so two equal TaskStates serialize identically.
"""
from __future__ import annotations
import json
from dataclasses import dataclass, field
from typing import Mapping, Sequence

_PRIVACY = frozenset({"PUBLIC", "LOCAL_ONLY", "PRIVATE", "SENSITIVE"})
_PROOF_STATES = frozenset({"OPEN", "PARTIAL", "PROVED", "FALSIFIED", "UNKNOWN"})


def _frozen(s) -> frozenset[str]:
    return frozenset(str(x) for x in (s or ()))


@dataclass(frozen=True)
class TaskState:
    task_id: str
    goal: str
    required_capability: str
    cir: Mapping | None = None
    context: Mapping = field(default_factory=dict)
    known: frozenset[str] = frozenset()
    unknown: frozenset[str] = frozenset()
    constraints: Mapping = field(default_factory=dict)
    hypotheses: frozenset[str] = frozenset()
    evidence_refs: frozenset[str] = frozenset()
    failed_attempts: frozenset[str] = frozenset()
    proof_state: str = "OPEN"
    reasoning_state: str = "IDLE"
    privacy: str = "LOCAL_ONLY"
    budget: Mapping = field(default_factory=dict)

    def __post_init__(self) -> None:
        if not self.task_id:
            raise ValueError("task_id must be non-empty")
        if not self.goal:
            raise ValueError("goal must be non-empty")
        if not self.required_capability:
            raise ValueError("required_capability must be non-empty")
        if self.privacy not in _PRIVACY:
            raise ValueError(f"privacy must be one of {sorted(_PRIVACY)}")
        if self.proof_state not in _PROOF_STATES:
            raise ValueError(f"proof_state must be one of {sorted(_PROOF_STATES)}")
        object.__setattr__(self, "known", _frozen(self.known))
        object.__setattr__(self, "unknown", _frozen(self.unknown))
        object.__setattr__(self, "hypotheses", _frozen(self.hypotheses))
        object.__setattr__(self, "evidence_refs", _frozen(self.evidence_refs))
        object.__setattr__(self, "failed_attempts", _frozen(self.failed_attempts))

    def to_dict(self) -> dict:
        """Canonical plain-dict form for the wire. Deterministic key order."""
        return {
            "task_id": self.task_id,
            "goal": self.goal,
            "required_capability": self.required_capability,
            "cir": dict(self.cir) if self.cir is not None else None,
            "context": dict(self.context),
            "known": sorted(self.known),
            "unknown": sorted(self.unknown),
            "constraints": dict(self.constraints),
            "hypotheses": sorted(self.hypotheses),
            "evidence_refs": sorted(self.evidence_refs),
            "failed_attempts": sorted(self.failed_attempts),
            "proof_state": self.proof_state,
            "reasoning_state": self.reasoning_state,
            "privacy": self.privacy,
            "budget": dict(self.budget),
        }

    def to_json(self) -> str:
        return json.dumps(self.to_dict(), sort_keys=True, separators=(",", ":"),
                          ensure_ascii=False)

    @classmethod
    def from_dict(cls, d: Mapping) -> "TaskState":
        required = {"task_id", "goal", "required_capability"}
        missing = required - set(d)
        if missing:
            raise ValueError(f"TaskState missing fields: {sorted(missing)}")
        return cls(
            task_id=str(d["task_id"]),
            goal=str(d["goal"]),
            required_capability=str(d["required_capability"]),
            cir=d.get("cir"),
            context=dict(d.get("context") or {}),
            known=_frozen(d.get("known") or ()),
            unknown=_frozen(d.get("unknown") or ()),
            constraints=dict(d.get("constraints") or {}),
            hypotheses=_frozen(d.get("hypotheses") or ()),
            evidence_refs=_frozen(d.get("evidence_refs") or ()),
            failed_attempts=_frozen(d.get("failed_attempts") or ()),
            proof_state=str(d.get("proof_state") or "OPEN"),
            reasoning_state=str(d.get("reasoning_state") or "IDLE"),
            privacy=str(d.get("privacy") or "LOCAL_ONLY"),
            budget=dict(d.get("budget") or {}),
        )

    def round_trip(self) -> "TaskState":
        """TaskState.from_dict(ts.to_dict()) must be identical to ts."""
        return TaskState.from_dict(self.to_dict())
