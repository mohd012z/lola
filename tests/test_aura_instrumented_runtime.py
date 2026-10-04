from dataclasses import dataclass

import pytest

from lola_aura_instrumented_runtime import InstrumentedProviderRuntime
from lola_aura_telemetry import RuntimeSnapshot, TelemetryStore


@dataclass
class Job:
    provider_id: str = "local-image:fixture"
    capability: str = "media.image.generate"


class Aura:
    def get_job(self, job_id):
        return Job()


@dataclass
class Evidence:
    byte_length: int = 123
    evidence_id: str = "artifact:sha256:test"


class Runtime:
    def __init__(self, error=None):
        self.aura = Aura()
        self.error = error

    def execute(self, job_id):
        if self.error:
            raise self.error
        return Evidence()


class Probe:
    def snapshot(self, path):
        return RuntimeSnapshot(None, 500)


class BrokenStore:
    def record(self, sample):
        raise OSError("disk unavailable")


def clock(values):
    iterator = iter(values)
    return lambda: next(iterator)


def test_success_records_measurement_without_changing_evidence():
    store = TelemetryStore()
    wrapper = InstrumentedProviderRuntime(Runtime(), store, probe=Probe(), clock=clock([1.0, 1.25]))
    evidence = wrapper.execute("job")
    assert evidence.evidence_id == "artifact:sha256:test"
    samples = store.recent("local-image:fixture", "media.image.generate")
    assert len(samples) == 1
    assert samples[0].success is True
    assert samples[0].elapsed_ms == 250
    assert samples[0].artifact_bytes == 123


def test_failure_records_failure_and_preserves_original_exception():
    store = TelemetryStore()
    error = RuntimeError("engine failed")
    wrapper = InstrumentedProviderRuntime(Runtime(error), store, probe=Probe(), clock=clock([2.0, 2.1]))
    with pytest.raises(RuntimeError, match="engine failed"):
        wrapper.execute("job")
    sample = store.recent("local-image:fixture", "media.image.generate")[0]
    assert sample.success is False
    assert sample.failure_class == "RuntimeError"


def test_telemetry_write_failure_cannot_break_successful_generation():
    wrapper = InstrumentedProviderRuntime(Runtime(), BrokenStore(), probe=Probe(), clock=clock([1.0, 1.1]))
    evidence = wrapper.execute("job")
    assert evidence.evidence_id == "artifact:sha256:test"


def test_probe_failure_cannot_break_generation():
    class BrokenProbe:
        def snapshot(self, path):
            raise OSError("probe failed")
    store = TelemetryStore()
    wrapper = InstrumentedProviderRuntime(Runtime(), store, probe=BrokenProbe(), clock=clock([1.0, 1.1]))
    wrapper.execute("job")
    sample = store.recent("local-image:fixture", "media.image.generate")[0]
    assert sample.available_ram_mb is None
    assert sample.available_storage_mb is None
