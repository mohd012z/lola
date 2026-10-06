"""CandidateIR — the return contract of a remote edge agent.

The server answers a TaskState with a CandidateIR: a CLAIM about the gap,
its provenance, and whether the remote side asserts it as verified. A
CandidateIR is NOT trusted knowledge — it is a candidate that must pass the
PHONE's epistemic fuse and admission gate before anything reaches trusted
memory. This keeps the security boundary one-directional: the edge proposes,
the phone disposes.

Frozen, deterministic, stdlib-only, wire-round-trippable.
"""
from __future__ import annotations
import json
from dataclasses import dataclass, field
from typing import Iterable, Mapping

_ORIGINS = frozenset({"EDGE", "CLOUD", "DEVICE", "HUMAN"})
_STATUSES = frozenset({"PROPOSED", "VERIFIED_CLAIMED", "REFUTED"})


@dataclass(frozen=True)
class CandidateIR:
    candidate_id: str
    task_id: str
    claim: str
    origin: str = "EDGE"
    status: str = "PROPOSED"
    evidence_refs: Iterable[str] = ()
    provenance: Mapping = field(default_factory=dict)

    def __post_init__(self) -> None:
        if not self.candidate_id:
            raise ValueError("candidate_id must be non-empty")
        if not self.task_id:
            raise ValueError("candidate_id/candidate must reference a task_id")
        if not self.claim:
            raise ValueError("claim must be non-empty")
        if self.origin not in _ORIGINS:
            raise ValueError(f"origin must be one of {sorted(_ORIGINS)}")
        if self.status not in _STATUSES:
            raise ValueError(f"status must be one of {sorted(_STATUSES)}")
        object.__setattr__(self, "evidence_refs",
                           frozenset(str(x) for x in (self.evidence_refs or ())))

    @property
    def asserts_verified(self) -> bool:
        return self.status == "VERIFIED_CLAIMED"

    def to_dict(self) -> dict:
        return {
            "candidate_id": self.candidate_id,
            "task_id": self.task_id,
            "claim": self.claim,
            "origin": self.origin,
            "status": self.status,
            "evidence_refs": sorted(self.evidence_refs),
            "provenance": dict(self.provenance),
        }

    def to_json(self) -> str:
        return json.dumps(self.to_dict(), sort_keys=True, separators=(",", ":"),
                          ensure_ascii=False)

    @classmethod
    def from_dict(cls, d: Mapping) -> "CandidateIR":
        required = {"candidate_id", "task_id", "claim"}
        missing = required - set(d)
        if missing:
            raise ValueError(f"CandidateIR missing fields: {sorted(missing)}")
        return cls(
            candidate_id=str(d["candidate_id"]),
            task_id=str(d["task_id"]),
            claim=str(d["claim"]),
            origin=str(d.get("origin") or "EDGE"),
            status=str(d.get("status") or "PROPOSED"),
            evidence_refs=frozenset(str(x) for x in (d.get("evidence_refs") or ())),
            provenance=dict(d.get("provenance") or {}),
        )

    def round_trip(self) -> "CandidateIR":
        return CandidateIR.from_dict(self.to_dict())
