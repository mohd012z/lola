import pytest

from lola_aura_adaptive_selector import EngineCandidate, SelectionMode, select_adaptive_engine
from lola_aura_engine_profile import DeviceBudget, EngineProfile
from lola_aura_engine_qualification import QualificationResult

CAP = "media.image.generate"


def qual(engine, status="QUALIFIED", rate=1.0):
    successes = 3 if status != "UNKNOWN" else 2
    return QualificationResult(engine, CAP, status == "QUALIFIED", status, (), successes, successes, 0, rate, 100, 100)


def candidate(engine, status="QUALIFIED", rate=1.0, quality=0.8, latency=100, priority=10,
              ram=0, storage=0, startup=0, available=True):
    return EngineCandidate(
        engine,
        qual(engine, status, rate),
        EngineProfile(engine, (CAP,), ram, storage, startup, latency, quality, priority),
        available,
    )


def test_production_excludes_unknown_and_rejected():
    with pytest.raises(LookupError):
        select_adaptive_engine([candidate("u", "UNKNOWN"), candidate("r", "REJECTED")], CAP, DeviceBudget(4096, 4096))


def test_benchmark_may_explicitly_select_unknown():
    selected = select_adaptive_engine([candidate("u", "UNKNOWN")], CAP, DeviceBudget(4096, 4096), mode=SelectionMode.BENCHMARK)
    assert selected.engine_id == "u"


def test_production_rejects_profile_with_unknown_resources_even_if_qualified():
    unknown_resources = candidate("u", ram=None, storage=None)
    with pytest.raises(LookupError):
        select_adaptive_engine([unknown_resources], CAP, DeviceBudget(4096, 4096))


def test_hard_gates_remove_unavailable_budget_and_quality_failures():
    good = candidate("good", quality=0.9, ram=1000)
    unavailable = candidate("off", quality=1.0, latency=1, available=False)
    heavy = candidate("heavy", quality=1.0, latency=1, ram=9000)
    low_quality = candidate("low", quality=0.5, latency=1)
    selected = select_adaptive_engine([unavailable, heavy, low_quality, good], CAP, DeviceBudget(2048, 4096), quality_floor=0.8)
    assert selected.engine_id == "good"


def test_ranking_prefers_priority_then_reliability_then_quality_latency():
    a = candidate("a", priority=20, rate=1.0, quality=1.0, latency=1)
    b = candidate("b", priority=10, rate=0.8, quality=0.8, latency=100)
    assert select_adaptive_engine([a, b], CAP, DeviceBudget(4096, 4096)).engine_id == "b"
    c = candidate("c", priority=10, rate=0.9, quality=0.7, latency=10)
    assert select_adaptive_engine([b, c], CAP, DeviceBudget(4096, 4096)).engine_id == "c"


def test_benchmark_known_metrics_rank_ahead_of_unknown_metrics_on_tie():
    known = candidate("known", status="UNKNOWN", latency=120, ram=512, storage=128)
    unknown = candidate("unknown", status="UNKNOWN", latency=None, ram=None, storage=None)
    selected = select_adaptive_engine(
        [unknown, known], CAP, DeviceBudget(4096, 4096), mode=SelectionMode.BENCHMARK
    )
    assert selected.engine_id == "known"


def test_stable_engine_id_breaks_full_tie():
    assert select_adaptive_engine([candidate("z"), candidate("a")], CAP, DeviceBudget(4096, 4096)).engine_id == "a"


def test_hysteresis_keeps_current_for_marginal_latency_improvement():
    current = candidate("current", latency=100)
    challenger = candidate("challenger", latency=90)
    selected = select_adaptive_engine([current, challenger], CAP, DeviceBudget(4096, 4096), current_engine_id="current")
    assert selected.engine_id == "current"


def test_hysteresis_allows_material_latency_improvement():
    current = candidate("current", latency=100)
    challenger = candidate("challenger", latency=80)
    selected = select_adaptive_engine([current, challenger], CAP, DeviceBudget(4096, 4096), current_engine_id="current")
    assert selected.engine_id == "challenger"


def test_hysteresis_with_unknown_current_latency_keeps_current_when_primary_tied():
    current = candidate("current", latency=None)
    challenger = candidate("challenger", latency=80)
    selected = select_adaptive_engine(
        [current, challenger], CAP, DeviceBudget(4096, 4096),
        current_engine_id="current", mode=SelectionMode.BENCHMARK,
    )
    assert selected.engine_id == "current"


def test_ineligible_current_gets_no_hysteresis_protection():
    current = candidate("current", latency=100, available=False)
    challenger = candidate("challenger", latency=99)
    selected = select_adaptive_engine([current, challenger], CAP, DeviceBudget(4096, 4096), current_engine_id="current")
    assert selected.engine_id == "challenger"
