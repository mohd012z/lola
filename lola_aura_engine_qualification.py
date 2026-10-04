"""Evidence-based qualification gate for AURA image engines.

Qualification consumes measured telemetry only. It never executes an engine,
changes ProviderRuntime state, or fabricates missing resource/quality evidence.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Tuple

from lola_aura_telemetry import TelemetryStore


@dataclass(frozen=True)
class QualificationPolicy:
    minimum_successes: int = 3
    minimum_success_rate: float = 0.80
    max_generation_ms: int | None = None
    max_artifact_bytes: int | None = None

    def __post_init__(self) -> None:
        if self.minimum_successes <= 0:
            raise ValueError("minimum_successes must be positive")
        if not 0.0 <= self.minimum_success_rate <= 1.0:
            raise ValueError("minimum_success_rate must be between 0 and 1")
        if self.max_generation_ms is not None and self.max_generation_ms <= 0:
            raise ValueError("max_generation_ms must be positive")
        if self.max_artifact_bytes is not None and self.max_artifact_bytes <= 0:
            raise ValueError("max_artifact_bytes must be positive")


@dataclass(frozen=True)
class QualificationResult:
    engine_id: str
    capability: str
    qualified: bool
    status: str
    reasons: Tuple[str, ...]
    samples: int
    successes: int
    failures: int
    success_rate: float
    max_successful_generation_ms: int
    max_artifact_bytes: int


def qualify_engine(
    store: TelemetryStore,
    engine_id: str,
    capability: str,
    policy: QualificationPolicy | None = None,
) -> QualificationResult:
    policy = policy or QualificationPolicy()
    agg = store.aggregate(engine_id, capability)
    rate = (agg.successes / agg.count) if agg.count else 0.0
    reasons: list[str] = []

    if agg.successes < policy.minimum_successes:
        reasons.append("insufficient_success_evidence")
    if agg.count and rate < policy.minimum_success_rate:
        reasons.append("success_rate_below_floor")
    if policy.max_generation_ms is not None and agg.successful_elapsed_max_ms > policy.max_generation_ms:
        reasons.append("generation_latency_exceeds_budget")
    if policy.max_artifact_bytes is not None and agg.artifact_max_bytes > policy.max_artifact_bytes:
        reasons.append("artifact_size_exceeds_budget")

    qualified = not reasons and agg.successes >= policy.minimum_successes
    status = "QUALIFIED" if qualified else ("UNKNOWN" if agg.successes < policy.minimum_successes else "REJECTED")
    return QualificationResult(
        engine_id=engine_id,
        capability=capability,
        qualified=qualified,
        status=status,
        reasons=tuple(reasons),
        samples=agg.count,
        successes=agg.successes,
        failures=agg.failures,
        success_rate=rate,
        max_successful_generation_ms=agg.successful_elapsed_max_ms,
        max_artifact_bytes=agg.artifact_max_bytes,
    )
