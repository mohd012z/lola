"""Neutral, auditable contracts for AURA execution-time provider routing."""
from __future__ import annotations

from dataclasses import asdict, dataclass, field
from hashlib import sha256
import json
from types import MappingProxyType
from typing import Any, Mapping, Protocol

from lola_aura_adaptive_selector import EngineCandidate, SelectionMode
from lola_aura_engine_profile import DeviceBudget, EngineProfile
from lola_aura_engine_qualification import QualificationResult


def _fingerprint_payload(payload: Mapping[str, object]) -> str:
    raw = json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return sha256(raw.encode("utf-8")).hexdigest()


def fingerprint_device_budget(budget: DeviceBudget) -> str:
    return _fingerprint_payload(asdict(budget))


def fingerprint_engine_profile(profile: EngineProfile) -> str:
    return _fingerprint_payload(asdict(profile))


def fingerprint_qualification(qualification: QualificationResult) -> str:
    return _fingerprint_payload(asdict(qualification))


@dataclass(frozen=True)
class ProductionAdmission:
    engine_id: str
    accepted: bool
    evidence_id: str
    source: str = "attested_device_qualification"

    def __post_init__(self) -> None:
        if not self.engine_id.strip():
            raise ValueError("engine_id is required")
        if not self.source.strip():
            raise ValueError("admission source is required")
        if self.accepted and not self.evidence_id.strip():
            raise ValueError("accepted production admission requires evidence_id")


@dataclass(frozen=True)
class RoutingContext:
    device_budget: DeviceBudget | None
    candidates: tuple[EngineCandidate, ...]
    mode: SelectionMode
    current_engine_id: str | None = None
    production_admissions: Mapping[str, ProductionAdmission] = field(default_factory=dict)
    require_production_admission: bool = False

    def __post_init__(self) -> None:
        object.__setattr__(self, "candidates", tuple(self.candidates))
        object.__setattr__(self, "mode", SelectionMode(self.mode))
        object.__setattr__(
            self,
            "production_admissions",
            MappingProxyType(dict(self.production_admissions)),
        )


@dataclass(frozen=True)
class RoutingDecision:
    provider_id: str
    engine_id: str
    mode: SelectionMode
    capsule_fingerprint: str
    qualification_id: str
    admission_id: str
    profile_fingerprint: str
    device_budget_fingerprint: str

    def __post_init__(self) -> None:
        if not self.provider_id.strip() or not self.engine_id.strip():
            raise ValueError("provider_id and engine_id are required")
        object.__setattr__(self, "mode", SelectionMode(self.mode))

    def fingerprint(self) -> str:
        return _fingerprint_payload({
            "provider_id": self.provider_id,
            "engine_id": self.engine_id,
            "mode": self.mode.value,
            "capsule_fingerprint": self.capsule_fingerprint,
            "qualification_id": self.qualification_id,
            "admission_id": self.admission_id,
            "profile_fingerprint": self.profile_fingerprint,
            "device_budget_fingerprint": self.device_budget_fingerprint,
        })


class ProviderRoutingStrategy(Protocol):
    def select(
        self,
        job: Any,
        providers: Mapping[str, Any],
        context: RoutingContext,
    ) -> RoutingDecision: ...
