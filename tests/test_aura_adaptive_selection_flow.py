import pytest

from lola_aura_adaptive_selector import EngineCandidate, SelectionMode, select_adaptive_engine
from lola_aura_engine_profile import DeviceBudget
from lola_aura_engine_qualification import QualificationPolicy, qualify_engine
from lola_aura_profile_estimator import estimate_engine_profile
from lola_aura_telemetry import TelemetrySample, TelemetryStore

CAP = "media.image.generate"


def add(store, engine, times, failures=0):
    for elapsed in times:
        store.record(TelemetrySample(engine, CAP, True, elapsed, 100))
    for _ in range(failures):
        store.record(TelemetrySample(engine, CAP, False, 9999, 0, "RuntimeError"))


def test_measured_flow_selects_qualified_engine_for_benchmark_learning():
    store = TelemetryStore()
    add(store, "steady", [150, 160, 155, 158])
    add(store, "fast", [90, 100, 95, 98])
    policy = QualificationPolicy(minimum_successes=3, minimum_success_rate=0.8)
    candidates = []
    for engine in ("steady", "fast"):
        q = qualify_engine(store, engine, CAP, policy)
        p = estimate_engine_profile(store, engine, CAP, configured_quality=0.8, priority=10)
        candidates.append(EngineCandidate(engine, q, p))
    selected = select_adaptive_engine(
        candidates, CAP, DeviceBudget(4096, 4096), mode=SelectionMode.BENCHMARK
    )
    assert selected.engine_id == "fast"


def test_measured_profile_without_resource_evidence_is_not_production_proof():
    store = TelemetryStore()
    add(store, "measured", [100, 110, 105])
    q = qualify_engine(store, "measured", CAP)
    p = estimate_engine_profile(store, "measured", CAP, configured_quality=0.8)
    with pytest.raises(LookupError):
        select_adaptive_engine([EngineCandidate("measured", q, p)], CAP, DeviceBudget(4096, 4096))


def test_faster_unknown_engine_cannot_become_production_default():
    store = TelemetryStore()
    add(store, "proven", [200, 210, 205])
    add(store, "unknown-fast", [20, 25])
    q1 = qualify_engine(store, "proven", CAP)
    measured = estimate_engine_profile(store, "proven", CAP, configured_quality=0.8)
    assert measured is not None
    q2 = qualify_engine(store, "unknown-fast", CAP)
    from lola_aura_engine_profile import EngineProfile
    p1 = EngineProfile("proven", (CAP,), 512, 128, 50, measured.expected_generation_ms, 0.8, 10)
    p2 = EngineProfile("unknown-fast", (CAP,), 256, 128, 25, 25, 0.9, 1)
    selected = select_adaptive_engine(
        [EngineCandidate("proven", q1, p1), EngineCandidate("unknown-fast", q2, p2)],
        CAP,
        DeviceBudget(4096, 4096),
    )
    assert selected.engine_id == "proven"
