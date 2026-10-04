import pytest

from lola_aura_engine_qualification import QualificationPolicy, qualify_engine
from lola_aura_telemetry import TelemetrySample, TelemetryStore


def record(store, success, elapsed=100, size=100):
    store.record(TelemetrySample(
        "local-image:fixture",
        "media.image.generate",
        success,
        elapsed,
        size if success else 0,
        "" if success else "RuntimeError",
    ))


def test_engine_stays_unknown_until_minimum_success_evidence():
    store = TelemetryStore()
    record(store, True)
    record(store, True)
    result = qualify_engine(store, "local-image:fixture", "media.image.generate")
    assert result.qualified is False
    assert result.status == "UNKNOWN"
    assert "insufficient_success_evidence" in result.reasons


def test_engine_qualifies_from_measured_reliability_and_budget():
    store = TelemetryStore()
    for elapsed in (100, 120, 150, 130):
        record(store, True, elapsed, 200)
    record(store, False, 9000)
    result = qualify_engine(
        store,
        "local-image:fixture",
        "media.image.generate",
        QualificationPolicy(minimum_successes=3, minimum_success_rate=0.8, max_generation_ms=200, max_artifact_bytes=500),
    )
    assert result.qualified is True
    assert result.status == "QUALIFIED"
    assert result.success_rate == 0.8
    assert result.max_successful_generation_ms == 150


def test_engine_is_rejected_when_reliability_is_below_floor():
    store = TelemetryStore()
    for _ in range(3):
        record(store, True)
    for _ in range(2):
        record(store, False)
    result = qualify_engine(store, "local-image:fixture", "media.image.generate")
    assert result.status == "REJECTED"
    assert "success_rate_below_floor" in result.reasons


def test_engine_is_rejected_when_measured_latency_exceeds_budget():
    store = TelemetryStore()
    for elapsed in (100, 150, 500):
        record(store, True, elapsed)
    result = qualify_engine(store, "local-image:fixture", "media.image.generate", QualificationPolicy(max_generation_ms=300))
    assert result.status == "REJECTED"
    assert "generation_latency_exceeds_budget" in result.reasons


def test_engine_is_rejected_when_artifact_budget_is_exceeded():
    store = TelemetryStore()
    for size in (100, 200, 1000):
        record(store, True, 100, size)
    result = qualify_engine(store, "local-image:fixture", "media.image.generate", QualificationPolicy(max_artifact_bytes=500))
    assert result.status == "REJECTED"
    assert "artifact_size_exceeds_budget" in result.reasons


def test_invalid_policy_fails_closed():
    with pytest.raises(ValueError):
        QualificationPolicy(minimum_successes=0)
    with pytest.raises(ValueError):
        QualificationPolicy(minimum_success_rate=1.1)
