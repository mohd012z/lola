import dataclasses

import pytest

from lola_aura_telemetry import DeviceProbe, TelemetrySample, TelemetryStore


def sample(i, success=True):
    return TelemetrySample(
        engine_id="fixture",
        capability="media.image.generate",
        success=success,
        elapsed_ms=100 + i,
        artifact_bytes=10 + i if success else 0,
        failure_class="" if success else "RuntimeError",
        timestamp_ms=i,
    )


def test_sample_is_immutable_and_contains_no_prompt_or_artifact_payload():
    s = sample(1)
    with pytest.raises(dataclasses.FrozenInstanceError):
        s.elapsed_ms = 2
    encoded = s.to_dict()
    assert "prompt" not in encoded
    assert "payload" not in encoded
    assert "references" not in encoded


def test_device_probe_keeps_ram_unknown_in_portable_probe():
    snapshot = DeviceProbe().snapshot(".")
    assert snapshot.available_ram_mb is None
    assert snapshot.available_storage_mb is None or snapshot.available_storage_mb >= 0


def test_recent_ring_is_bounded_but_lifetime_aggregate_is_not_evicted():
    store = TelemetryStore(recent_limit=32)
    for i in range(40):
        store.record(sample(i, success=i % 4 != 0))
    assert len(store.recent("fixture", "media.image.generate")) == 32
    agg = store.aggregate("fixture", "media.image.generate")
    assert agg.count == 40
    assert agg.successes == 30
    assert agg.failures == 10


def test_failed_latency_does_not_define_successful_latency():
    store = TelemetryStore()
    store.record(TelemetrySample("fixture", "media.image.generate", True, 120, 50))
    store.record(TelemetrySample("fixture", "media.image.generate", False, 9999, 0, "Timeout"))
    agg = store.aggregate("fixture", "media.image.generate")
    assert agg.successful_elapsed_total_ms == 120
    assert agg.successful_elapsed_max_ms == 120
    assert agg.artifact_total_bytes == 50


def test_invalid_measurements_fail_closed():
    with pytest.raises(ValueError):
        TelemetrySample("fixture", "media.image.generate", True, -1)
    with pytest.raises(ValueError):
        TelemetryStore(recent_limit=0)
