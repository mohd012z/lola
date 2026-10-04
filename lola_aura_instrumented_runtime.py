"""Non-authoritative telemetry wrapper around AURA ProviderRuntime."""
from __future__ import annotations

import time
from typing import Callable

from lola_aura_telemetry import DeviceProbe, TelemetrySample, TelemetryStore, now_ms


class InstrumentedProviderRuntime:
    def __init__(self, runtime, store: TelemetryStore, *, probe=None, clock: Callable[[], float] = time.monotonic) -> None:
        self.runtime = runtime
        self.store = store
        self.probe = probe or DeviceProbe()
        self.clock = clock

    def execute(self, job_id: str):
        job = self.runtime.aura.get_job(job_id)
        engine_id = str(job.provider_id)
        capability = str(job.capability)
        try:
            snapshot = self.probe.snapshot(".")
        except Exception:
            snapshot = None
        start = self.clock()
        try:
            evidence = self.runtime.execute(job_id)
        except Exception as exc:
            elapsed = max(0, int((self.clock() - start) * 1000))
            self._record(TelemetrySample(
                engine_id=engine_id,
                capability=capability,
                success=False,
                elapsed_ms=elapsed,
                artifact_bytes=0,
                failure_class=type(exc).__name__,
                available_ram_mb=getattr(snapshot, "available_ram_mb", None),
                available_storage_mb=getattr(snapshot, "available_storage_mb", None),
                timestamp_ms=now_ms(),
            ))
            raise
        elapsed = max(0, int((self.clock() - start) * 1000))
        self._record(TelemetrySample(
            engine_id=engine_id,
            capability=capability,
            success=True,
            elapsed_ms=elapsed,
            artifact_bytes=int(evidence.byte_length),
            available_ram_mb=getattr(snapshot, "available_ram_mb", None),
            available_storage_mb=getattr(snapshot, "available_storage_mb", None),
            timestamp_ms=now_ms(),
        ))
        return evidence

    def _record(self, sample: TelemetrySample) -> None:
        try:
            self.store.record(sample)
        except Exception:
            # Telemetry is observational only and must never alter execution authority.
            pass
