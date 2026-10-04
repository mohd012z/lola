"""AURA-SEED: bounded execution kernel for LOLA.

Kernel_AI owns semantic/cognitive authority. AURA-SEED owns bounded provider
selection and job orchestration. This module intentionally does not execute
providers or grant authority; it provides deterministic contracts that later
adapters can implement for local, LAN, or remote media/tool engines.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from hashlib import sha256
from typing import Mapping, Tuple


class JobState(str, Enum):
    QUEUED = "QUEUED"
    RUNNING = "RUNNING"
    VALIDATING = "VALIDATING"
    COMPLETED = "COMPLETED"
    FAILED = "FAILED"
    BLOCKED = "BLOCKED"
    CANCELLED = "CANCELLED"


@dataclass(frozen=True)
class ExecutionCapsule:
    """Immutable semantic/authority boundary passed from Kernel_AI to AURA."""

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
        object.__setattr__(self, "must", tuple(self.must))
        object.__setattr__(self, "must_not", tuple(self.must_not))
        object.__setattr__(self, "references", tuple(self.references))
        object.__setattr__(self, "allowed_locations", tuple(x.upper() for x in self.allowed_locations))
        object.__setattr__(self, "success_conditions", tuple(self.success_conditions))
        object.__setattr__(self, "resource_limit", dict(self.resource_limit))


@dataclass(frozen=True)
class CapabilityProvider:
    provider_id: str
    capabilities: Tuple[str, ...]
    location: str
    quality: float
    cost: float = 1.0
    available: bool = True

    def supports(self, capability: str) -> bool:
        return capability in self.capabilities


@dataclass(frozen=True)
class ArtifactRepresentation:
    """Representation ladder: reveal only what the current decision needs."""

    artifact_id: str
    content_hash: str
    metadata: Mapping[str, object] = field(default_factory=dict)
    summary: str = ""
    structural_features: Mapping[str, object] = field(default_factory=dict)
    keyframes: Tuple[str, ...] = field(default_factory=tuple)
    storage_ref: str = ""

    def view(self, level: int):
        if level == 0:
            return self.content_hash
        if level == 1:
            return dict(self.metadata)
        if level == 2:
            return self.summary
        if level == 3:
            return dict(self.structural_features)
        if level == 4:
            return tuple(self.keyframes)
        if level == 5:
            return self.storage_ref
        raise ValueError("representation level must be 0..5")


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


@dataclass(frozen=True)
class StateDelta:
    job_id: str
    before: JobState
    after: JobState


class AuraSeed:
    """Small deterministic AURA control surface.

    Selection order is deliberately conservative:
    compatibility -> authority/location -> quality floor -> lowest cost.
    It never treats provider availability as execution authority.
    """

    def __init__(self) -> None:
        self._providers: dict[str, CapabilityProvider] = {}
        self._jobs: dict[str, JobTicket] = {}
        self._idempotency: dict[tuple[str, str], str] = {}

    def register(self, provider: CapabilityProvider) -> None:
        self._providers[provider.provider_id] = provider

    def select_provider(self, capability: str, capsule: ExecutionCapsule) -> CapabilityProvider:
        allowed = set(capsule.allowed_locations)
        candidates = []
        for provider in self._providers.values():
            location = provider.location.upper()
            if not provider.available or not provider.supports(capability):
                continue
            if location not in allowed:
                continue
            if location == "REMOTE" and not capsule.network_allowed:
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
    ) -> JobTicket:
        key = (str(episode_id), str(task_id))
        existing = self._idempotency.get(key)
        if existing:
            return self._jobs[existing]
        raw = "\x1f".join((key[0], key[1], capability, capsule.goal))
        job_id = "aura-" + sha256(raw.encode("utf-8")).hexdigest()[:16]
        provider = self.select_provider(capability, capsule)
        ticket = JobTicket(
            job_id=job_id,
            episode_id=key[0],
            task_id=key[1],
            capability=capability,
            capsule=capsule,
            provider_id=provider.provider_id,
        )
        self._jobs[job_id] = ticket
        self._idempotency[key] = job_id
        return ticket

    def transition(self, job_id: str, new_state: JobState) -> StateDelta | None:
        ticket = self._jobs[job_id]
        new_state = JobState(new_state)
        if ticket.state == new_state:
            return None
        before = ticket.state
        ticket.state = new_state
        return StateDelta(job_id=job_id, before=before, after=new_state)

    def get_job(self, job_id: str) -> JobTicket:
        return self._jobs[job_id]
