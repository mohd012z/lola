from lola_aura_profile_estimator import estimate_engine_profile
from lola_aura_telemetry import TelemetrySample, TelemetryStore


def test_fewer_than_three_successes_produces_no_profile():
    store = TelemetryStore()
    for elapsed in (100, 120):
        store.record(TelemetrySample("e", "media.image.generate", True, elapsed, 50))
    assert estimate_engine_profile(store, "e", "media.image.generate") is None


def test_three_successes_use_conservative_max_latency_without_fabricating_resources():
    store = TelemetryStore()
    for elapsed in (100, 250, 150):
        store.record(TelemetrySample("e", "media.image.generate", True, elapsed, 50))
    profile = estimate_engine_profile(store, "e", "media.image.generate", configured_quality=0.8)
    assert profile is not None
    assert profile.expected_generation_ms == 250
    assert profile.min_ram_mb is None
    assert profile.min_storage_mb is None
    assert profile.expected_startup_ms is None
    assert profile.quality == 0.8


def test_failure_does_not_raise_measured_success_latency():
    store = TelemetryStore()
    for elapsed in (100, 110, 120):
        store.record(TelemetrySample("e", "media.image.generate", True, elapsed, 50))
    store.record(TelemetrySample("e", "media.image.generate", False, 9000, 0, "Timeout"))
    profile = estimate_engine_profile(store, "e", "media.image.generate")
    assert profile.expected_generation_ms == 120
