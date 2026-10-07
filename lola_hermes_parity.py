"""LOLA Hermes-class capability contracts for mobile/desktop surfaces.

Capability parity is semantic: LOLA keeps its own Kernel/Aura/evidence architecture.
Backends are registered explicitly and never gain authority from chat/source text.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import Any, Callable, Iterable, Mapping


class ParityStatus(str, Enum):
    GREEN_NATIVE = "GREEN_NATIVE"
    GREEN_LOCAL = "GREEN_LOCAL"
    YELLOW_CONNECTOR = "YELLOW_CONNECTOR"
    YELLOW_REMOTE = "YELLOW_REMOTE"
    BLOCKED_POLICY = "BLOCKED_POLICY"
    RED_MISSING = "RED_MISSING"


class Risk(str, Enum):
    READ = "read"
    WRITE = "write"
    EXECUTE = "execute"
    EXTERNAL = "external"
    SENSITIVE = "sensitive"


@dataclass(frozen=True)
class Capability:
    id: str
    family: str
    verbs: tuple[str, ...]
    platforms: tuple[str, ...]
    backend: str
    permissions: tuple[str, ...] = ()
    resource_cost: str = "low"
    evidence: bool = True
    status: ParityStatus = ParityStatus.RED_MISSING
    risk: Risk = Risk.READ


class CapabilityRegistry:
    def __init__(self) -> None:
        self._items: dict[str, Capability] = {}
        self._handlers: dict[str, Callable[..., Any]] = {}

    def register(self, capability: Capability, handler: Callable[..., Any] | None = None) -> None:
        if capability.id in self._items:
            raise ValueError(f"duplicate capability: {capability.id}")
        self._items[capability.id] = capability
        if handler is not None:
            self._handlers[capability.id] = handler

    def get(self, capability_id: str) -> Capability:
        return self._items[capability_id]

    def list(self, family: str | None = None) -> tuple[Capability, ...]:
        values = self._items.values()
        if family:
            values = (c for c in values if c.family == family)
        return tuple(sorted(values, key=lambda c: c.id))

    def invoke(self, capability_id: str, *, granted: Iterable[str] = (), **kwargs: Any) -> Any:
        cap = self.get(capability_id)
        grants = set(granted)
        missing = set(cap.permissions) - grants
        if missing:
            raise PermissionError(f"missing capability permissions: {sorted(missing)}")
        handler = self._handlers.get(capability_id)
        if handler is None:
            raise RuntimeError(f"backend unavailable: {capability_id}")
        return handler(**kwargs)

    def parity(self) -> Mapping[str, ParityStatus]:
        return {c.id: c.status for c in self.list()}


HERMES_FAMILIES = (
    "workspace", "files", "preview", "terminal", "process", "code_execution",
    "web", "browser", "memory", "session_search", "skills", "todo", "clarify",
    "delegation", "scheduler", "mcp", "providers", "vision", "image", "voice",
    "video", "device", "desktop", "messaging", "integrations", "activity", "protocols",
)


def default_registry() -> CapabilityRegistry:
    r = CapabilityRegistry()
    specs = [
        Capability("workspace.project", "workspace", ("create","switch","list"), ("android","desktop","cli"), "work_session", status=ParityStatus.GREEN_LOCAL),
        Capability("files.workspace", "files", ("search","read","create","patch","diff"), ("android","desktop","cli"), "workspace", ("workspace.read",), "medium", True, ParityStatus.GREEN_LOCAL),
        Capability("preview.artifact", "preview", ("open","close","annotate"), ("android","desktop"), "artifact_preview", status=ParityStatus.GREEN_NATIVE),
        Capability("terminal.execute", "terminal", ("run",), ("desktop","cli","android"), "sandbox", ("exec.run",), "high", True, ParityStatus.YELLOW_REMOTE, Risk.EXECUTE),
        Capability("process.manage", "process", ("start","status","cancel","output"), ("android","desktop","cli"), "process_backend", ("exec.run",), "high", True, ParityStatus.YELLOW_REMOTE, Risk.EXECUTE),
        Capability("code.execute", "code_execution", ("run",), ("android","desktop","cli"), "sandbox", ("exec.code",), "high", True, ParityStatus.YELLOW_REMOTE, Risk.EXECUTE),
        Capability("web.search", "web", ("search","extract"), ("android","desktop","cli"), "web_gateway", ("network.read",), "medium", True, ParityStatus.YELLOW_CONNECTOR),
        Capability("browser.interact", "browser", ("navigate","snapshot","select","type","scroll","back","forward","close"), ("android","desktop"), "browser_tool", ("network.read",), "high", True, ParityStatus.YELLOW_CONNECTOR),
        Capability("memory.core", "memory", ("save","recall","search"), ("android","desktop","cli"), "lola_memory", ("memory.use",), "low", True, ParityStatus.GREEN_LOCAL),
        Capability("session.search", "session_search", ("search","read"), ("android","desktop","cli"), "session_index", ("memory.use",), status=ParityStatus.GREEN_LOCAL),
        Capability("skills.registry", "skills", ("list","view","enable","disable"), ("android","desktop","cli"), "skills", status=ParityStatus.GREEN_LOCAL),
        Capability("task.todo", "todo", ("list","add","update","remove"), ("android","desktop","cli"), "task_graph", status=ParityStatus.GREEN_LOCAL),
        Capability("task.clarify", "clarify", ("ask",), ("android","desktop","cli"), "interaction_gateway", status=ParityStatus.GREEN_NATIVE),
        Capability("agent.delegate", "delegation", ("delegate","cancel","status"), ("android","desktop","cli"), "agent_dispatcher", ("agent.delegate",), "high", True, ParityStatus.GREEN_LOCAL, Risk.EXECUTE),
        Capability("schedule.jobs", "scheduler", ("create","list","update","pause","resume","run","remove"), ("android","desktop","cli"), "scheduler", ("schedule.manage",), "medium", True, ParityStatus.GREEN_LOCAL, Risk.WRITE),
        Capability("mcp.client", "mcp", ("discover","call","resources","prompts"), ("android","desktop","cli"), "connector_bus", ("connector.use",), "medium", True, ParityStatus.YELLOW_CONNECTOR),
        Capability("provider.models", "providers", ("list","configure","select"), ("android","desktop","cli"), "provider_manager", ("provider.manage",), status=ParityStatus.YELLOW_CONNECTOR),
        Capability("media.vision", "vision", ("analyze",), ("android","desktop"), "aura", ("media.read",), "high", True, ParityStatus.YELLOW_CONNECTOR),
        Capability("media.image", "image", ("generate",), ("android","desktop"), "media_provider", ("media.generate",), "high", True, ParityStatus.YELLOW_CONNECTOR, Risk.EXTERNAL),
        Capability("media.voice", "voice", ("listen","speak"), ("android","desktop"), "aura_voice", ("microphone.use",), "medium", True, ParityStatus.YELLOW_CONNECTOR),
        Capability("media.video", "video", ("analyze","generate"), ("android","desktop"), "media_provider", ("media.generate",), "high", True, ParityStatus.YELLOW_REMOTE, Risk.EXTERNAL),
        Capability("device.android", "device", ("observe","open","select","scroll","type","back"), ("android",), "device_bridge", ("device.control",), "medium", True, ParityStatus.GREEN_NATIVE, Risk.SENSITIVE),
        Capability("device.desktop", "desktop", ("observe","open","focus","select","scroll","type"), ("desktop",), "desktop_bridge", ("desktop.control",), "medium", True, ParityStatus.YELLOW_CONNECTOR, Risk.SENSITIVE),
        Capability("message.send", "messaging", ("send",), ("android","desktop","cli"), "connector_bus", ("message.send",), "medium", True, ParityStatus.YELLOW_CONNECTOR, Risk.EXTERNAL),
        Capability("integration.external", "integrations", ("discover","call"), ("android","desktop","cli"), "connector_bus", ("connector.use",), "medium", True, ParityStatus.YELLOW_CONNECTOR),
        Capability("activity.stream", "activity", ("subscribe","cancel"), ("android","desktop","cli"), "tool_activity", status=ParityStatus.GREEN_LOCAL),
        Capability("protocol.mcp", "protocols", ("serve","connect"), ("android","desktop","cli"), "protocol_adapter", ("connector.use",), "medium", True, ParityStatus.YELLOW_CONNECTOR),
    ]
    for spec in specs:
        r.register(spec)
    return r


def missing_families(registry: CapabilityRegistry) -> tuple[str, ...]:
    present = {c.family for c in registry.list()}
    return tuple(f for f in HERMES_FAMILIES if f not in present)
