"""Evidence-gated adaptive selection for AURA image engines."""
from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import Iterable, Optional

from lola_aura_engine_profile import DeviceBudget, EngineProfile, profile_fits
from lola_aura_engine_qualification import QualificationResult


class SelectionMode(str, Enum):
    PRODUCTION = "PRODUCTION"
    BENCHMARK = "BENCHMARK"


@dataclass(frozen=True)
class EngineCandidate:
    engine_id: str
    qualification: QualificationResult
    profile: Optional[EngineProfile]
    available: bool = True

    def __post_init__(self) -> None:
        if not self.engine_id.strip():
            raise ValueError("engine_id is required")
        if self.profile is not None and self.profile.engine_id != self.engine_id:
            raise ValueError("candidate/profile engine identity mismatch")
        if self.qualification.engine_id != self.engine_id:
            raise ValueError("candidate/qualification engine identity mismatch")


@dataclass(frozen=True)
class SelectionPolicy:
    hysteresis_fraction: float = 0.15

    def __post_init__(self) -> None:
        if not 0.0 <= self.hysteresis_fraction < 1.0:
            raise ValueError("hysteresis_fraction must be in [0, 1)")


def _eligible(
    candidate: EngineCandidate,
    capability: str,
    budget: DeviceBudget,
    quality_floor: float,
    mode: SelectionMode,
) -> bool:
    if not candidate.available or candidate.profile is None:
        return False
    status = candidate.qualification.status
    if status == "REJECTED":
        return False
    if mode == SelectionMode.PRODUCTION and status != "QUALIFIED":
        return False
    if mode == SelectionMode.BENCHMARK and status not in {"QUALIFIED", "UNKNOWN"}:
        return False
    if candidate.qualification.capability != capability:
        return False
    if candidate.profile.quality < quality_floor:
        return False
    return profile_fits(
        candidate.profile,
        budget,
        capability,
        allow_unknown=(mode == SelectionMode.BENCHMARK),
    )


def _known_first(value: int | None) -> tuple[int, int]:
    return (1, 0) if value is None else (0, value)


def _rank(candidate: EngineCandidate) -> tuple:
    p = candidate.profile
    assert p is not None
    q = candidate.qualification
    return (
        p.priority,
        -q.success_rate,
        -p.quality,
        _known_first(p.expected_generation_ms),
        _known_first(p.min_ram_mb),
        _known_first(p.min_storage_mb),
        candidate.engine_id,
    )


def select_adaptive_engine(
    candidates: Iterable[EngineCandidate],
    capability: str,
    budget: DeviceBudget,
    *,
    quality_floor: float = 0.0,
    mode: SelectionMode = SelectionMode.PRODUCTION,
    current_engine_id: str | None = None,
    policy: SelectionPolicy | None = None,
) -> EngineCandidate:
    if not 0.0 <= quality_floor <= 1.0:
        raise ValueError("quality_floor must be between 0 and 1")
    policy = policy or SelectionPolicy()
    eligible = [c for c in candidates if _eligible(c, capability, budget, quality_floor, mode)]
    if not eligible:
        raise LookupError("no eligible AURA engine for selection")
    challenger = min(eligible, key=_rank)
    if current_engine_id is None or challenger.engine_id == current_engine_id:
        return challenger
    current = next((c for c in eligible if c.engine_id == current_engine_id), None)
    if current is None:
        return challenger

    cp, np = current.profile, challenger.profile
    assert cp is not None and np is not None
    cq, nq = current.qualification, challenger.qualification
    same_primary = (
        cp.priority == np.priority
        and cq.success_rate == nq.success_rate
        and cp.quality == np.quality
    )
    if not same_primary:
        return challenger

    current_latency = cp.expected_generation_ms
    challenger_latency = np.expected_generation_ms
    if (
        current_latency is None
        or challenger_latency is None
        or current_latency <= 0
        or challenger_latency <= 0
    ):
        return current
    improvement = (current_latency - challenger_latency) / current_latency
    return challenger if improvement >= policy.hysteresis_fraction else current
