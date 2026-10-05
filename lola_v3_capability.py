"""Canonical capability truth and execution path for LOLA V3."""
from __future__ import annotations

import concurrent.futures
import time
import uuid
from dataclasses import dataclass, field
from enum import Enum, IntEnum
from typing import Any, Callable, Iterable


class CapabilityStatus(IntEnum):
    ABSENT = 0
    CONTRACT_ONLY = 1
    AVAILABLE = 2
    READY = 3
    RUNNING = 4
    VERIFIED = 5


class RiskClass(str, Enum):
    LOW = "LOW"
    MEDIUM = "MEDIUM"
    HIGH = "HIGH"


class CapabilityError(RuntimeError):
    pass


class DuplicateCapability(CapabilityError):
    pass


class CapabilityUnavailable(CapabilityError):
    pass


@dataclass(frozen=True)
class ExecutionResult:
    operation_id: str
    capability_id: str
    provider: str
    status: str
    success: bool
    output: Any = None
    error: str = ""
    started_at: float = 0.0
    finished_at: float = 0.0
    duration_ms: float = 0.0
    evidence: tuple[Any, ...] = ()
    resource_usage: dict[str, Any] = field(default_factory=dict)
    verification_state: str = "UNVERIFIED"


@dataclass(frozen=True)
class Capability:
    capability_id: str
    handler: Callable[[Any], Any]
    status: CapabilityStatus = CapabilityStatus.AVAILABLE
    permissions: frozenset[str] = field(default_factory=frozenset)
    provider: str = "lola"
    description: str = ""
    risk_class: RiskClass = RiskClass.LOW
    resource_cost: str = "LOW"
    timeout_seconds: float | None = 30.0
    cancellation_support: bool = False

    def __post_init__(self) -> None:
        if not self.capability_id or not self.capability_id.strip():
            raise ValueError("capability_id must be non-empty")
        if not callable(self.handler):
            raise TypeError("handler must be callable")
        if self.timeout_seconds is not None and self.timeout_seconds <= 0:
            raise ValueError("timeout_seconds must be positive or None")


class CapabilityRegistry:
    """Single source of truth for capability discovery and execution."""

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
        return tuple(cap for _, cap in sorted(self._capabilities.items()) if cap.status >= minimum_status)


class CapabilityBroker:
    """Canonical execution gateway; failures become data rather than Chat crashes."""

    def __init__(self, registry: CapabilityRegistry, *, granted_permissions: Iterable[str] = ()) -> None:
        self.registry = registry
        self.granted_permissions = frozenset(granted_permissions)

    def _result(self, capability_id: str, provider: str, status: str, success: bool, started: float, *, output: Any = None, error: str = "", verification_state: str = "UNVERIFIED") -> ExecutionResult:
        finished = time.monotonic()
        return ExecutionResult(
            operation_id=uuid.uuid4().hex,
            capability_id=capability_id,
            provider=provider,
            status=status,
            success=success,
            output=output,
            error=error,
            started_at=started,
            finished_at=finished,
            duration_ms=max(0.0, (finished - started) * 1000.0),
            verification_state=verification_state,
        )

    def execute(self, capability_id: str, payload: Any, *, cancelled: Callable[[], bool] | None = None) -> ExecutionResult:
        started = time.monotonic()
        capability = self.registry.get(capability_id)
        if capability is None:
            return self._result(capability_id, "", "UNAVAILABLE", False, started, error="unknown capability")
        if capability.status is not CapabilityStatus.VERIFIED:
            return self._result(capability_id, capability.provider, "UNAVAILABLE", False, started, error=f"capability is {capability.status.name}", verification_state=capability.status.name)
        missing = capability.permissions - self.granted_permissions
        if missing:
            return self._result(capability_id, capability.provider, "PERMISSION_DENIED", False, started, error=f"missing permissions: {', '.join(sorted(missing))}", verification_state="VERIFIED")
        if cancelled is not None and cancelled():
            return self._result(capability_id, capability.provider, "CANCELLED", False, started, error="cancelled before execution", verification_state="VERIFIED")

        executor = concurrent.futures.ThreadPoolExecutor(max_workers=1, thread_name_prefix="lola-cap")
        future = executor.submit(capability.handler, payload)
        try:
            output = future.result(timeout=capability.timeout_seconds)
            return self._result(capability_id, capability.provider, "COMPLETED", True, started, output=output, verification_state="VERIFIED")
        except concurrent.futures.TimeoutError:
            future.cancel()
            return self._result(capability_id, capability.provider, "TIMEOUT", False, started, error="execution timed out", verification_state="VERIFIED")
        except Exception as exc:
            return self._result(capability_id, capability.provider, "FAILED", False, started, error=f"{type(exc).__name__}: {exc}", verification_state="VERIFIED")
        finally:
            executor.shutdown(wait=False, cancel_futures=True)


@dataclass(frozen=True)
class LegacyCapabilityAdapter:
    """Expose existing LOLA code without falsely certifying it as verified."""

    capability_id: str
    handler: Callable[[Any], Any]
    permissions: frozenset[str] = field(default_factory=frozenset)
    description: str = "Existing LOLA capability"
    risk_class: RiskClass = RiskClass.LOW
    resource_cost: str = "LOW"
    timeout_seconds: float | None = 30.0
    cancellation_support: bool = False

    def capability(self, *, status: CapabilityStatus = CapabilityStatus.READY) -> Capability:
        return Capability(
            capability_id=self.capability_id,
            handler=self.handler,
            status=status,
            permissions=self.permissions,
            provider="legacy-lola",
            description=self.description,
            risk_class=self.risk_class,
            resource_cost=self.resource_cost,
            timeout_seconds=self.timeout_seconds,
            cancellation_support=self.cancellation_support,
        )
