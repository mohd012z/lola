"""P0 shared event contract for observable LOLA agent execution.

Events are immutable and JSON-serializable for future Android adapters.
"""
from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any, Mapping

_ALLOWED = frozenset({
    "request.accepted", "context.resolved", "model.started", "model.completed",
    "tool.started", "tool.completed", "tool.failed",
    "agent.completed", "agent.failed", "agent.cancelled",
})


@dataclass(frozen=True)
class RuntimeEvent:
    session_id: str
    sequence: int
    kind: str
    payload: Mapping[str, Any]

    def __post_init__(self) -> None:
        if not isinstance(self.session_id, str) or not self.session_id.strip():
            raise ValueError("session_id must be nonempty")
        if not isinstance(self.sequence, int) or isinstance(self.sequence, bool) or self.sequence < 1:
            raise ValueError("sequence must be a positive integer")
        if self.kind not in _ALLOWED:
            raise ValueError(f"Unknown runtime event kind: {self.kind}")
        if not isinstance(self.payload, Mapping):
            raise TypeError("payload must be a mapping")
        serialized = json.dumps(dict(self.payload), allow_nan=False, sort_keys=True)
        object.__setattr__(self, "payload", json.loads(serialized))

    def as_dict(self) -> dict[str, Any]:
        return {
            "session_id": self.session_id,
            "sequence": self.sequence,
            "kind": self.kind,
            "payload": dict(self.payload),
        }


def event_from_dict(value: Mapping[str, Any]) -> RuntimeEvent:
    if not isinstance(value, Mapping):
        raise TypeError("event must be a mapping")
    if set(value) != {"session_id", "sequence", "kind", "payload"}:
        raise ValueError("Unexpected or missing event fields")
    return RuntimeEvent(
        session_id=value["session_id"],
        sequence=value["sequence"],
        kind=value["kind"],
        payload=value["payload"],
    )
