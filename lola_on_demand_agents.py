"""LOLA 12-agent on-demand registry and fail-closed dispatcher.

This module does not execute shell commands, use the network, or modify repositories.
Agents are descriptors; actual integrations must be separately reviewed and approved.
"""
from dataclasses import dataclass
from enum import Enum
from typing import Callable, Dict, Mapping, Optional
import uuid
from threading import Lock


class AgentId(str, Enum):
    ORCHESTRATOR = "orchestrator"
    RESEARCH = "research"
    DEVELOPER = "developer"
    BUILDER = "builder"
    TESTER = "tester"
    REPAIR = "repair_doctor"
    SECURITY = "security"
    MEMORY = "memory"
    DOCUMENT = "document_ai"
    ANDROID = "android"
    INTEGRATION = "integration"
    VERIFIER = "verifier"


@dataclass(frozen=True)
class AgentSpec:
    agent: AgentId
    description: str


SPECS = (
    AgentSpec(AgentId.ORCHESTRATOR, "Task planning and delegation proposals"),
    AgentSpec(AgentId.RESEARCH, "Source-backed research"),
    AgentSpec(AgentId.DEVELOPER, "Code design and review"),
    AgentSpec(AgentId.BUILDER, "Build planning and diagnostics"),
    AgentSpec(AgentId.TESTER, "Test planning and evaluation"),
    AgentSpec(AgentId.REPAIR, "Root-cause analysis"),
    AgentSpec(AgentId.SECURITY, "Security assessment"),
    AgentSpec(AgentId.MEMORY, "Local knowledge indexing"),
    AgentSpec(AgentId.DOCUMENT, "Document parsing and OCR planning"),
    AgentSpec(AgentId.ANDROID, "Android APK and UI diagnostics"),
    AgentSpec(AgentId.INTEGRATION, "API and connector design"),
    AgentSpec(AgentId.VERIFIER, "Independent evidence verification"),
)


@dataclass(frozen=True)
class TaskRequest:
    agent: AgentId
    prompt: str
    requested_by_user: bool = False
    allow_external_actions: bool = False


@dataclass(frozen=True)
class TaskResult:
    task_id: str
    agent: AgentId
    status: str
    output: str


Handler = Callable[[str], str]


class OnDemandSwarm:
    """No worker threads, timers, loops, or automatic delegation."""

    def __init__(self, handlers: Optional[Mapping[AgentId, Handler]] = None):
        self._handlers: Dict[AgentId, Handler] = dict(handlers or {})
        self._guard = Lock()

    def list_agents(self):
        return SPECS

    def dispatch(self, request: TaskRequest) -> TaskResult:
        if request.requested_by_user is not True:
            raise PermissionError("Explicit user request required")
        if request.allow_external_actions is not False:
            raise PermissionError("External actions require a separate scoped authorization system")
        if not isinstance(request.agent, AgentId):
            raise ValueError("Unknown agent")
        if not isinstance(request.prompt, str) or not request.prompt.strip():
            raise ValueError("Task prompt required")
        if not self._guard.acquire(blocking=False):
            raise RuntimeError("Only one agent may run at a time")
        try:
            handler = self._handlers.get(request.agent)
            if handler is None:
                return TaskResult(str(uuid.uuid4()), request.agent, "unavailable",
                                  "No approved handler registered; no work executed")
            task_id = str(uuid.uuid4())
            try:
                output = handler(request.prompt)
                return TaskResult(task_id, request.agent, "completed", str(output))
            except Exception as exc:
                return TaskResult(task_id, request.agent, "failed",
                                  "Handler failed: " + type(exc).__name__)
        finally:
            self._guard.release()
