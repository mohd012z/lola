"""Canonical capability truth and execution path for LOLA V3.

M2 deliberately keeps orchestration small: discovery and execution share one
registry, and proven legacy engines are exposed through adapters rather than
rewritten.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import IntEnum
from typing import Any, Callable, Iterable


class CapabilityStatus(IntEnum):
    ABSENT = 0
    CONTRACT_ONLY = 1
    AVAILABLE = 2
    READY = 3
    RUNNING = 4
    VERIFIED = 5


class CapabilityError(RuntimeError):
    pass


class DuplicateCapability(CapabilityError):
    pass


class CapabilityUnavailable(CapabilityError):
    pass


@dataclass(frozen=True)
class Capability:
    capability_id: str
    handler: Callable[[Any], Any]
    status: CapabilityStatus = CapabilityStatus.AVAILABLE
    permissions: frozenset[str] = field(default_factory=frozenset)
    provider: str = "lola"
    description: str = ""

    def __post_init__(self) -> None:
        if not self.capability_id or not self.capability_id.strip():
            raise ValueError("capability_id must be non-empty")
        if not callable(self.handler):
            raise TypeError("handler must be callable")


class CapabilityRegistry:
    """Single source of truth used by both discovery and execution."""

    def __init__(self) -> None:
        self._capabilities: dict[str, Capability] = {}

    def register(self, capability: Capability) -> None:
        key = capability.capability_id
        if key in self._capabilities:
            raise DuplicateCapability(key)
        self._capabilities[key] = capability

    def get(self, capability_id: str) -> Capability | None:
        return self._capabilities.get(capability_id)

    def require(self, capability_id: str) -> Capability:
        capability = self.get(capability_id)
        if capability is None:
            raise CapabilityUnavailable(f"unknown capability: {capability_id}")
        return capability

    def discover(self, *, minimum_status: CapabilityStatus = CapabilityStatus.AVAILABLE) -> tuple[Capability, ...]:
        return tuple(
            cap for _, cap in sorted(self._capabilities.items())
            if cap.status >= minimum_status
        )


class CapabilityBroker:
    """The only M2 execution gateway for registered capabilities."""

    def __init__(self, registry: CapabilityRegistry, *, granted_permissions: Iterable[str] = ()) -> None:
        self.registry = registry
        self.granted_permissions = frozenset(granted_permissions)

    def execute(self, capability_id: str, payload: Any) -> Any:
        capability = self.registry.require(capability_id)
        if capability.status is not CapabilityStatus.VERIFIED:
            raise CapabilityUnavailable(
                f"capability {capability_id} is {capability.status.name}, not VERIFIED"
            )
        missing = capability.permissions - self.granted_permissions
        if missing:
            raise PermissionError(
                f"capability {capability_id} requires permissions: {', '.join(sorted(missing))}"
            )
        return capability.handler(payload)


@dataclass(frozen=True)
class LegacyCapabilityAdapter:
    """Expose a proven LOLA callable without duplicating its implementation."""

    capability_id: str
    handler: Callable[[Any], Any]
    permissions: frozenset[str] = field(default_factory=frozenset)
    description: str = "Existing LOLA capability"

    def capability(self) -> Capability:
        return Capability(
            capability_id=self.capability_id,
            handler=self.handler,
            status=CapabilityStatus.VERIFIED,
            permissions=self.permissions,
            provider="legacy-lola",
            description=self.description,
        )
