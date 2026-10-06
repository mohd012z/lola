"""GapPackage — section 30: what a neural fallback RECEIVES, not the whole
conversation.

When CEE escalates to a neural model, send only:
    GOAL / KNOWN / UNKNOWN / CONSTRAINTS / EVIDENCE /
    FAILED_ATTEMPTS / REQUESTED_CAPABILITY / number

This keeps the neural engine's cognitive surface bounded: it cannot see the
reasoning state, the memory, or the task graph — only the fields of the gap.
Frozen, deterministic, stdlib-only, wire-round-trippable (canonical sorted
JSON) so the same gap encodes identically every time.
"""
from __future__ import annotations
import json
from dataclasses import dataclass, field
from typing import Iterable, Mapping

_CAPABILITY_RE = __import__("re").compile(r"^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*$")


@dataclass(frozen=True)
class GapPackage:
    goal: str
    known: Iterable[str] = ()
    unknown: Iterable[str] = ()
    constraints: Mapping = field(default_factory=dict)
    evidence: Iterable[str] = ()
    failed_attempts: Iterable[str] = ()
    requested_capability: str = ""
    number: int = 1

    def __post_init__(self) -> None:
        if not self.goal:
            raise ValueError("goal must be non-empty")
        if self.number < 1:
            raise ValueError("number must be >= 1")
        if self.requested_capability and not _CAPABILITY_RE.match(self.requested_capability):
            raise ValueError(
                f"requested_capability must be a dotted snake identifier, got {self.requested_capability!r}")
        object.__setattr__(self, "known", frozenset(str(x) for x in (self.known or ())))
        object.__setattr__(self, "unknown", frozenset(str(x) for x in (self.unknown or ())))
        object.__setattr__(self, "evidence", frozenset(str(x) for x in (self.evidence or ())))
        object.__setattr__(self, "failed_attempts", frozenset(str(x) for x in (self.failed_attempts or ())))

    def to_dict(self) -> dict:
        """Canonical plain-dict form (the ONLY thing the engine may see)."""
        return {
            "goal": self.goal,
            "known": sorted(self.known),
            "unknown": sorted(self.unknown),
            "constraints": dict(self.constraints),
            "evidence": sorted(self.evidence),
            "failed_attempts": sorted(self.failed_attempts),
            "requested_capability": self.requested_capability,
            "number": self.number,
        }

    def to_json(self) -> str:
        return json.dumps(self.to_dict(), sort_keys=True, separators=(",", ":"),
                          ensure_ascii=False)

    @classmethod
    def from_dict(cls, d: Mapping) -> "GapPackage":
        if "goal" not in d:
            raise ValueError("GapPackage missing 'goal'")
        return cls(
            goal=str(d["goal"]),
            known=frozenset(str(x) for x in (d.get("known") or ())),
            unknown=frozenset(str(x) for x in (d.get("unknown") or ())),
            constraints=dict(d.get("constraints") or {}),
            evidence=frozenset(str(x) for x in (d.get("evidence") or ())),
            failed_attempts=frozenset(str(x) for x in (d.get("failed_attempts") or ())),
            requested_capability=str(d.get("requested_capability") or ""),
            number=int(d.get("number") or 1),
        )

    def round_trip(self) -> "GapPackage":
        return GapPackage.from_dict(self.to_dict())
