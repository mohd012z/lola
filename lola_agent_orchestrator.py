"""Bounded, explicit agent task orchestration for LOLA.

All execution is synchronous and governed by the registered tool permissions.
"""
from __future__ import annotations

from dataclasses import dataclass
from threading import Event
from typing import Any, Mapping, Sequence

from lola_tool_registry import ToolRegistry
from lola_session_store import SessionStore
from lola_runtime_events import RuntimeEvent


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
    events: tuple[RuntimeEvent, ...] = ()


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
        cancel: Event | None = None,
    ) -> AgentOutcome:
        if not isinstance(session_id, str) or not session_id.strip():
            raise ValueError("session_id must be nonempty")
        if not isinstance(steps, (list, tuple)):
            raise TypeError("steps must be a list or tuple")
        if len(steps) > self.max_steps:
            raise ValueError("task exceeds max_steps")
        results: list[Any] = []
        events: list[RuntimeEvent] = []

        def emit(kind: str, payload: Mapping[str, Any]) -> None:
            event = RuntimeEvent(session_id, len(events) + 1, kind, payload)
            events.append(event)
            self.store.append(session_id, "event", kind, provenance="runtime:event", metadata=event.as_dict())
        for index, step in enumerate(steps):
            if cancel is not None and cancel.is_set():
                emit("agent.cancelled", {"completed": len(results)})
                return AgentOutcome(session_id, len(results), tuple(results), True, "Cancelled", tuple(events))
            if not isinstance(step, AgentStep):
                raise TypeError(f"Invalid step at index {index}")
            emit("tool.started", {"step": index + 1, "tool": step.tool})
            try:
                result = self.registry.execute(step.tool, step.arguments, permissions=permissions)
            except Exception as exc:
                emit("tool.failed", {"step": index + 1, "tool": step.tool, "error": type(exc).__name__})
                emit("agent.failed", {"completed": len(results), "error": type(exc).__name__})
                return AgentOutcome(session_id, len(results), tuple(results), True, type(exc).__name__, tuple(events))
            results.append(result)
            emit("tool.completed", {"step": index + 1, "tool": step.tool})
        if cancel is not None and cancel.is_set():
            emit("agent.cancelled", {"completed": len(results)})
            return AgentOutcome(session_id, len(results), tuple(results), True, "Cancelled", tuple(events))
        emit("agent.completed", {"completed": len(results)})
        return AgentOutcome(session_id, len(results), tuple(results), False, None, tuple(events))
