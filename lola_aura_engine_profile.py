"""Resource-aware image engine profiling for AURA.

Profiles are small policy inputs. They do not execute engines or override
ExecutionCapsule authority; they help AURA choose a suitable local engine before
heavy model startup.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable, Tuple


@dataclass(frozen=True)
class EngineProfile:
    engine_id: str
    capabilities: Tuple[str, ...] = ("media.image.generate",)
    min_ram_mb: int = 0
    min_storage_mb: int = 0
    expected_startup_ms: int = 0
    expected_generation_ms: int = 0
    quality: float = 0.0
    priority: int = 100

    def __post_init__(self) -> None:
        if not self.engine_id.strip():
            raise ValueError("engine_id is required")
        if any(v < 0 for v in (self.min_ram_mb, self.min_storage_mb, self.expected_startup_ms, self.expected_generation_ms)):
            raise ValueError("resource requirements cannot be negative")
        if not 0.0 <= float(self.quality) <= 1.0:
            raise ValueError("quality must be between 0 and 1")
        object.__setattr__(self, "capabilities", tuple(self.capabilities))


@dataclass(frozen=True)
class DeviceBudget:
    available_ram_mb: int
    available_storage_mb: int
    max_startup_ms: int | None = None
    max_generation_ms: int | None = None

    def __post_init__(self) -> None:
        if self.available_ram_mb < 0 or self.available_storage_mb < 0:
            raise ValueError("available resources cannot be negative")


def profile_fits(profile: EngineProfile, budget: DeviceBudget, capability: str) -> bool:
    if capability not in profile.capabilities:
        return False
    if profile.min_ram_mb > budget.available_ram_mb or profile.min_storage_mb > budget.available_storage_mb:
        return False
    if budget.max_startup_ms is not None and profile.expected_startup_ms > budget.max_startup_ms:
        return False
    if budget.max_generation_ms is not None and profile.expected_generation_ms > budget.max_generation_ms:
        return False
    return True


def select_engine_profile(
    profiles: Iterable[EngineProfile],
    budget: DeviceBudget,
    capability: str,
    *,
    quality_floor: float = 0.0,
) -> EngineProfile:
    if not 0.0 <= quality_floor <= 1.0:
        raise ValueError("quality_floor must be between 0 and 1")
    candidates = [
        p for p in profiles
        if p.quality >= quality_floor and profile_fits(p, budget, capability)
    ]
    if not candidates:
        raise LookupError("no image engine fits the capability and device budget")
    # Prefer explicit priority, then better quality, then lower memory/storage/startup.
    return min(candidates, key=lambda p: (
        p.priority,
        -p.quality,
        p.min_ram_mb,
        p.min_storage_mb,
        p.expected_startup_ms,
        p.engine_id,
    ))
