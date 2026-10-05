import pytest

from lola_aura_engine_profile import DeviceBudget, EngineProfile, profile_fits, select_engine_profile


def test_profile_must_fit_ram_storage_and_capability():
    profile = EngineProfile("tiny", min_ram_mb=1024, min_storage_mb=800, quality=0.7)
    assert profile_fits(profile, DeviceBudget(2048, 1000), "media.image.generate")
    assert not profile_fits(profile, DeviceBudget(512, 1000), "media.image.generate")
    assert not profile_fits(profile, DeviceBudget(2048, 500), "media.image.generate")
    assert not profile_fits(profile, DeviceBudget(2048, 1000), "media.video.generate")


def test_latency_budget_is_a_hard_gate():
    profile = EngineProfile("slow", min_ram_mb=0, min_storage_mb=0, expected_startup_ms=5000, expected_generation_ms=20000, quality=0.9)
    assert not profile_fits(profile, DeviceBudget(4096, 4096, max_startup_ms=1000), "media.image.generate")
    assert not profile_fits(profile, DeviceBudget(4096, 4096, max_generation_ms=5000), "media.image.generate")


def test_unknown_resources_fail_closed_in_production_but_benchmark_can_admit():
    profile = EngineProfile("unknown", min_ram_mb=None, min_storage_mb=None, quality=0.8)
    budget = DeviceBudget(4096, 4096)
    assert not profile_fits(profile, budget, "media.image.generate")
    assert profile_fits(profile, budget, "media.image.generate", allow_unknown=True)


def test_unknown_latency_fails_only_when_latency_budget_requires_proof():
    profile = EngineProfile("unknown-latency", min_ram_mb=512, min_storage_mb=256, expected_generation_ms=None, quality=0.8)
    assert profile_fits(profile, DeviceBudget(4096, 4096), "media.image.generate")
    constrained = DeviceBudget(4096, 4096, max_generation_ms=5000)
    assert not profile_fits(profile, constrained, "media.image.generate")
    assert profile_fits(profile, constrained, "media.image.generate", allow_unknown=True)


def test_selection_respects_quality_floor_before_priority():
    tiny = EngineProfile("tiny", min_ram_mb=512, min_storage_mb=0, quality=0.70, priority=1)
    better = EngineProfile("better", min_ram_mb=1500, min_storage_mb=0, quality=0.92, priority=10)
    selected = select_engine_profile([tiny, better], DeviceBudget(2048, 4096), "media.image.generate", quality_floor=0.85)
    assert selected.engine_id == "better"


def test_selection_prefers_priority_then_quality_within_budget():
    a = EngineProfile("a", min_ram_mb=1200, min_storage_mb=0, quality=0.80, priority=10)
    b = EngineProfile("b", min_ram_mb=1000, min_storage_mb=0, quality=0.90, priority=10)
    selected = select_engine_profile([a, b], DeviceBudget(2048, 4096), "media.image.generate")
    assert selected.engine_id == "b"


def test_no_silent_fallback_when_budget_cannot_run_engine():
    heavy = EngineProfile("heavy", min_ram_mb=8192, min_storage_mb=0, quality=0.99)
    with pytest.raises(LookupError):
        select_engine_profile([heavy], DeviceBudget(2048, 4096), "media.image.generate")


def test_invalid_profile_values_fail_closed():
    with pytest.raises(ValueError):
        EngineProfile("bad", min_ram_mb=-1)
    with pytest.raises(ValueError):
        EngineProfile("bad", quality=1.1)
