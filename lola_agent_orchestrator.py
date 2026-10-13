"""Bounded, explicit agent task orchestration for LOLA.

All execution is synchronous and governed by the registered tool permissions.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping, Sequence

from lola_tool_registry import ToolRegistry
from lola_session_store import SessionStore


@dataclass(frozen=True)
class AgentStep:
    tool: str
    arguments: Mapping[str, Any]


@dataclass(frozen=True)
class AgentOutcome:
    session_id: str
    completed: int
    results: tuple[Any, ...]
    stopped: bool
    error: str | None


class AgentOrchestrator:
    def __init__(self, registry: ToolRegistry, store: SessionStore, *, max_steps: int = 16) -> None:
        if not isinstance(max_steps, int) or isinstance(max_steps, bool) or max_steps < 1:
            raise ValueError("max_steps must be a positive integer")
        self.registry = registry
        self.store = store
        self.max_steps = max_steps

    def execute(
        self,
        session_id: str,
        steps: Sequence[AgentStep],
        *,
        permissions: frozenset[str] = frozenset(),
    ) -> AgentOutcome:
        if not isinstance(session_id, str) or not session_id.strip():
            raise ValueError("session_id must be nonempty")
        if not isinstance(steps, (list, tuple)):
            raise TypeError("steps must be a list or tuple")
        if len(steps) > self.max_steps:
            raise ValueError("task exceeds max_steps")
        results: list[Any] = []
        for index, step in enumerate(steps):
            if not isinstance(step, AgentStep):
                raise TypeError(f"Invalid step at index {index}")
            self.store.append(
                session_id, "agent", step.tool,
                provenance="agent:dispatch",
                metadata={"step": index + 1, "status": "started"},
            )
            try:
                result = self.registry.execute(step.tool, step.arguments, permissions=permissions)
            except Exception as exc:
                self.store.append(
                    session_id, "agent", type(exc).__name__,
                    provenance="agent:dispatch",
                    metadata={"step": index + 1, "status": "failed"},
                )
                return AgentOutcome(session_id, len(results), tuple(results), True, type(exc).__name__)
            results.append(result)
            self.store.append(
                session_id, "agent", step.tool,
                provenance="agent:dispatch",
                metadata={"step": index + 1, "status": "completed"},
            )
        return AgentOutcome(session_id, len(results), tuple(results), False, None)
