"""AURA-SEED: bounded execution kernel for LOLA.

Kernel_AI owns semantic/cognitive authority. AURA-SEED owns bounded provider
selection and job orchestration. Provider availability never grants authority.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from hashlib import sha256
import json
from types import MappingProxyType
from typing import Mapping, Tuple


class JobState(str, Enum):
    QUEUED = "QUEUED"
    RUNNING = "RUNNING"
    VALIDATING = "VALIDATING"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    BLOCKED = "BLOCKED"
    CANCELLED = "CANCELLED"


_TERMINAL = frozenset({JobState.COMPLETED, JobState.FAILED, JobState.BLOCKED, JobState.CANCELLED})
_ALLOWED_TRANSITIONS = {
    JobState.QUEUED: frozenset({JobState.RUNNING, JobState.BLOCKED, JobState.CANCELLED}),
    JobState.RUNNING: frozenset({JobState.VALIDATING, JobState.FAILED, JobState.BLOCKED, JobState.CANCELLED}),
    JobState.VALIDATING: frozenset({JobState.COMPLETED, JobState.FAILED, JobState.BLOCKED, JobState.CANCELLED}),
    JobState.COMPLETED: frozenset(),
    JobState.FAILED: frozenset(),
    JobState.BLOCKED: frozenset(),
    JobState.CANCELLED: frozenset(),
}


@dataclass(frozen=True)
class ExecutionCapsule:
    """Deeply immutable semantic/authority boundary from Kernel_AI to AURA."""
    goal: str
    must: Tuple[str, ...] = field(default_factory=tuple)
    must_not: Tuple[str, ...] = field(default_factory=tuple)
    references: Tuple[str, ...] = field(default_factory=tuple)
    quality_floor: float = 0.0
    allowed_locations: Tuple[str, ...] = ("LOCAL", "LAN")
    network_allowed: bool = False
    resource_limit: Mapping[str, float] = field(default_factory=dict)
    success_conditions: Tuple[str, ...] = field(default_factory=tuple)

    def __post_init__(self) -> None:
        if not self.goal.strip():
            raise ValueError("goal is required")
        if not 0.0 <= float(self.quality_floor) <= 1.0:
            raise ValueError("quality_floor must be between 0 and 1")
        limits = {str(k): float(v) for k, v in self.resource_limit.items()}
        if any(v < 0 for v in limits.values()):
            raise ValueError("resource limits must be >= 0")
        locations = tuple(str(x).upper() for x in self.allowed_locations)
        if not locations:
            raise ValueError("at least one allowed location is required")
        object.__setattr__(self, "must", tuple(self.must))
        object.__setattr__(self, "must_not", tuple(self.must_not))
        object.__setattr__(self, "references", tuple(self.references))
        object.__setattr__(self, "allowed_locations", locations)
        object.__setattr__(self, "success_conditions", tuple(self.success_conditions))
        object.__setattr__(self, "resource_limit", MappingProxyType(limits))

    def fingerprint(self) -> str:
        payload = {
            "goal": self.goal,
            "must": self.must,
            "must_not": self.must_not,
            "references": self.references,
            "quality_floor": float(self.quality_floor),
            "allowed_locations": self.allowed_locations,
            "network_allowed": bool(self.network_allowed),
            "resource_limit": dict(sorted(self.resource_limit.items())),
            "success_conditions": self.success_conditions,
        }
        raw = json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
        return sha256(raw.encode("utf-8")).hexdigest()


@dataclass(frozen=True)
class CapabilityProvider:
    provider_id: str
    capabilities: Tuple[str, ...]
    location: str
    quality: float
    cost: float = 1.0
    available: bool = True

    def __post_init__(self) -> None:
        if not self.provider_id:
            raise ValueError("provider_id is required")
        if not self.capabilities:
            raise ValueError("at least one capability is required")
        if not 0.0 <= float(self.quality) <= 1.0:
            raise ValueError("quality must be between 0 and 1")
        if float(self.cost) < 0:
            raise ValueError("cost must be >= 0")
        object.__setattr__(self, "capabilities", tuple(self.capabilities))
        object.__setattr__(self, "location", self.location.upper())

    def supports(self, capability: str) -> bool:
        return capability in self.capabilities


@dataclass(frozen=True)
class ArtifactRepresentation:
    artifact_id: str
    content_hash: str
    metadata: Mapping[str, object] = field(default_factory=dict)
    summary: str = ""
    structural_features: Mapping[str, object] = field(default_factory=dict)
    keyframes: Tuple[str, ...] = field(default_factory=tuple)
    storage_ref: str = ""

    def view(self, level: int):
        views = {0: self.content_hash, 1: dict(self.metadata), 2: self.summary,
                 3: dict(self.structural_features), 4: tuple(self.keyframes), 5: self.storage_ref}
        if level not in views:
            raise ValueError("representation level must be 0..5")
        return views[level]


@dataclass
class JobTicket:
    job_id: str
    episode_id: str
    task_id: str
    capability: str
    capsule: ExecutionCapsule
    provider_id: str | None = None
    state: JobState = JobState.QUEUED
    artifact_ref: str | None = None
    failure: str | None = None
    routing_decision_id: str | None = None


@dataclass(frozen=True)
class StateDelta:
    job_id: str
    before: JobState
    after: JobState


class AuraSeed:
    """Deterministic AURA control surface with fail-closed state transitions."""
    def __init__(self) -> None:
        self._providers: dict[str, CapabilityProvider] = {}
        self._jobs: dict[str, JobTicket] = {}
        self._idempotency: dict[tuple[str, str, str, str], str] = {}
        self._binding_modes: dict[tuple[str, str, str, str], bool] = {}

    def register(self, provider: CapabilityProvider) -> None:
        self._providers[provider.provider_id] = provider

    def providers(self) -> Mapping[str, CapabilityProvider]:
        return MappingProxyType(dict(self._providers))

    def select_provider(self, capability: str, capsule: ExecutionCapsule) -> CapabilityProvider:
        allowed = set(capsule.allowed_locations)
        candidates = []
        for provider in self._providers.values():
            if not provider.available or not provider.supports(capability):
                continue
            if provider.location not in allowed:
                continue
            if provider.location == "REMOTE" and not capsule.network_allowed:
                continue
            if provider.quality < capsule.quality_floor:
                continue
            candidates.append(provider)
        if not candidates:
            raise LookupError(f"no provider satisfies {capability!r} and capsule gates")
        return min(candidates, key=lambda p: (p.cost, -p.quality, p.provider_id))

    def create_job(
        self,
        episode_id: str,
        task_id: str,
        capability: str,
        capsule: ExecutionCapsule,
        *,
        defer_provider_binding: bool = False,
    ) -> JobTicket:
        key = (str(episode_id), str(task_id), str(capability), capsule.fingerprint())
        existing = self._idempotency.get(key)
        if existing:
            if self._binding_modes.get(key, False) != bool(defer_provider_binding):
                raise ValueError("idempotent_job_binding_mode_mismatch")
            return self._jobs[existing]
        provider_id = None
        if not defer_provider_binding:
            provider_id = self.select_provider(capability, capsule).provider_id
        raw = "\x1f".join(key)
        job_id = "aura-" + sha256(raw.encode("utf-8")).hexdigest()[:16]
        ticket = JobTicket(job_id, key[0], key[1], capability, capsule, provider_id)
        self._jobs[job_id] = ticket
        self._idempotency[key] = job_id
        self._binding_modes[key] = bool(defer_provider_binding)
        return ticket

    def transition(self, job_id: str, new_state: JobState) -> StateDelta | None:
        ticket = self._jobs[job_id]
        new_state = JobState(new_state)
        if ticket.state == new_state:
            return None
        before = ticket.state
        if new_state not in _ALLOWED_TRANSITIONS[before]:
            raise ValueError(f"illegal AURA job transition: {before.value} -> {new_state.value}")
        ticket.state = new_state
        return StateDelta(job_id, before, new_state)

    def get_job(self, job_id: str) -> JobTicket:
        return self._jobs[job_id]
