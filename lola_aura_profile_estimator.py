"""Evidence-based conversion of AURA telemetry into engine profiles."""
from __future__ import annotations

from typing import Optional

from lola_aura_engine_profile import EngineProfile
from lola_aura_telemetry import TelemetryStore


def estimate_engine_profile(
    store: TelemetryStore,
    engine_id: str,
    capability: str,
    *,
    minimum_successes: int = 3,
    configured_quality: float = 0.0,
    priority: int = 100,
) -> Optional[EngineProfile]:
    if minimum_successes <= 0:
        raise ValueError("minimum_successes must be positive")
    aggregate = store.aggregate(engine_id, capability)
    if aggregate.successes < minimum_successes:
        return None
    # Only latency is evidenced by these samples. RAM/model footprint remain unknown
    # and therefore use EngineProfile's neutral 0 sentinel rather than fabricated data.
    return EngineProfile(
        engine_id=engine_id,
        capabilities=(capability,),
        min_ram_mb=0,
        min_storage_mb=0,
        expected_startup_ms=0,
        expected_generation_ms=aggregate.successful_elapsed_max_ms,
        quality=float(configured_quality),
        priority=int(priority),
    )
