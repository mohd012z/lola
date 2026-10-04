"""Privacy-safe, bounded runtime telemetry for AURA engine execution."""
from __future__ import annotations

from collections import defaultdict, deque
from dataclasses import asdict, dataclass
import shutil
import time
from typing import Deque, Dict, Optional, Tuple

SCHEMA_VERSION = 1


@dataclass(frozen=True)
class RuntimeSnapshot:
    available_ram_mb: Optional[int] = None
    available_storage_mb: Optional[int] = None


@dataclass(frozen=True)
class TelemetrySample:
    engine_id: str
    capability: str
    success: bool
    elapsed_ms: int
    artifact_bytes: int = 0
    failure_class: str = ""
    available_ram_mb: Optional[int] = None
    available_storage_mb: Optional[int] = None
    timestamp_ms: int = 0
    schema_version: int = SCHEMA_VERSION

    def __post_init__(self) -> None:
        if not self.engine_id.strip() or not self.capability.strip():
            raise ValueError("engine_id and capability are required")
        if self.elapsed_ms < 0 or self.artifact_bytes < 0:
            raise ValueError("telemetry measurements cannot be negative")
        if self.schema_version != SCHEMA_VERSION:
            raise ValueError("unsupported telemetry schema")

    def to_dict(self) -> dict:
        return asdict(self)


@dataclass(frozen=True)
class TelemetryAggregate:
    count: int = 0
    successes: int = 0
    failures: int = 0
    successful_elapsed_total_ms: int = 0
    successful_elapsed_max_ms: int = 0
    artifact_total_bytes: int = 0
    artifact_max_bytes: int = 0


class DeviceProbe:
    def snapshot(self, path: str = ".") -> RuntimeSnapshot:
        storage = None
        try:
            storage = int(shutil.disk_usage(path).free // (1024 * 1024))
        except Exception:
            pass
        # Portable stdlib does not provide reliable cross-platform available RAM.
        return RuntimeSnapshot(available_ram_mb=None, available_storage_mb=storage)


class TelemetryStore:
    def __init__(self, recent_limit: int = 32) -> None:
        if recent_limit <= 0:
            raise ValueError("recent_limit must be positive")
        self.recent_limit = int(recent_limit)
        self._recent: Dict[Tuple[str, str], Deque[TelemetrySample]] = defaultdict(
            lambda: deque(maxlen=self.recent_limit)
        )
        self._aggregates: Dict[Tuple[str, str], TelemetryAggregate] = {}

    def record(self, sample: TelemetrySample) -> None:
        key = (sample.engine_id, sample.capability)
        self._recent[key].append(sample)
        old = self._aggregates.get(key, TelemetryAggregate())
        success = 1 if sample.success else 0
        failure = 0 if sample.success else 1
        elapsed_total = old.successful_elapsed_total_ms + (sample.elapsed_ms if sample.success else 0)
        elapsed_max = max(old.successful_elapsed_max_ms, sample.elapsed_ms if sample.success else 0)
        artifact_total = old.artifact_total_bytes + (sample.artifact_bytes if sample.success else 0)
        artifact_max = max(old.artifact_max_bytes, sample.artifact_bytes if sample.success else 0)
        self._aggregates[key] = TelemetryAggregate(
            count=old.count + 1,
            successes=old.successes + success,
            failures=old.failures + failure,
            successful_elapsed_total_ms=elapsed_total,
            successful_elapsed_max_ms=elapsed_max,
            artifact_total_bytes=artifact_total,
            artifact_max_bytes=artifact_max,
        )

    def recent(self, engine_id: str, capability: str) -> Tuple[TelemetrySample, ...]:
        return tuple(self._recent.get((engine_id, capability), ()))

    def aggregate(self, engine_id: str, capability: str) -> TelemetryAggregate:
        return self._aggregates.get((engine_id, capability), TelemetryAggregate())


def now_ms() -> int:
    return int(time.time() * 1000)
