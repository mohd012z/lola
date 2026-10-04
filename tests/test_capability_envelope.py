"""Tests for lola_capability_envelope — one kernel, three runtime envelopes."""
from __future__ import annotations

import pytest

import lola_cognition_ladder as ladder
from lola_capability_envelope import (
    EVIDENCE_CLASSES,
    MEMORY_MODEL,
    PROTOCOL_VERSION,
    CapabilityEnvelope,
    EnvelopeError,
    RuntimeProfile,
    build_envelope,
    heavy_envelope,
    portable_envelope,
    run_envelope_smoke,
    universal_envelope,
)


# -- the invariants that must NOT change -------------------------------------

@pytest.mark.parametrize("env_factory", [
    lambda: portable_envelope(),
    lambda: portable_envelope(models={"tiny": 1_000_000_000}),
    lambda: universal_envelope(),
    lambda: heavy_envelope(models={"tiny": 1_000_000_000, "big": 7_000_000_000}),
])
def test_same_kernel_protocol_memory_evidence(env_factory):
    env = env_factory()
    assert env.protocol == PROTOCOL_VERSION
    assert env.memory_model == MEMORY_MODEL
    assert tuple(env.evidence_classes) == EVIDENCE_CLASSES


def test_unknown_runtime_rejected():
    with pytest.raises(EnvelopeError, match="unknown runtime"):
        RuntimeProfile(runtime="wasm")


def test_negative_budget_rejected():
    with pytest.raises(EnvelopeError, match="budget"):
        RuntimeProfile(runtime="android", budget_tokens=-1)


# -- envelope changes with runtime -------------------------------------------

def test_android_offline_is_base_only():
    env = portable_envelope()
    assert env.reachable_levels == ("L0", "L1", "L2", "L3", "L4", "L8")
    assert set(env.excluded) >= {"L5", "L6", "L7"}
    assert env.tier_names == ()


def test_android_with_small_gguf_reaches_L5_only():
    env = portable_envelope(models={"tinyllama": 1_100_000_000})
    assert env.has_level("L5")
    assert not env.has_level("L6")
    assert "tiny_local" in env.tier_names and "large_local" not in env.tier_names
    assert not env.has_level("L7")


def test_android_with_large_gguf_reaches_L6_not_L5():
    env = portable_envelope(models={"qwen7b": 7_600_000_000})
    assert env.has_level("L6")
    assert not env.has_level("L5")


def test_network_adds_L7():
    env = portable_envelope(has_network=True)
    assert env.has_level("L7")
    assert "remote_optional" in env.tier_names


def test_heavy_reaches_everything():
    env = heavy_envelope(models={"tiny": 1_000_000_000, "big": 7_000_000_000})
    assert env.reachable_levels == (
        "L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8")


def test_no_human_excludes_L8():
    env = portable_envelope(human_available=False)
    assert not env.has_level("L8")
    assert "L8" in env.excluded


def test_unknown_params_model_counts_as_small():
    # a header without dims (params None) is treated as the small rung —
    # the safe, conservative choice for an unknown-size model.
    env = portable_envelope(models={"mystery": None})
    assert env.has_level("L5")


# -- composes with the real shared ladder ------------------------------------

def test_ladder_rung_differs_by_envelope():
    # A pure model gap climbs to the cheapest REGISTERED model rung. The same
    # smallest_capability() call, different envelopes, different rungs — proof
    # the envelope plugs into the single shared decision path.
    assert ladder.smallest_capability(
        gap_type="MODEL", tiers=set(portable_envelope().tier_names)
    ).level not in ("L5", "L6", "L7")
    assert ladder.smallest_capability(
        gap_type="MODEL",
        tiers=set(portable_envelope(models={"tiny": 1_000_000_000}).tier_names)
    ).level == "L5"
    assert ladder.smallest_capability(
        gap_type="MODEL",
        tiers=set(universal_envelope().tier_names),
        network_available=True,
    ).level == "L7"
    assert ladder.smallest_capability(
        gap_type="MODEL",
        tiers=set(heavy_envelope(models={"tiny": 1_000_000_000}).tier_names),
        network_available=True,
    ).level == "L5"


def test_registry_roundtrip():
    env = heavy_envelope(models={"tiny": 1_000_000_000, "big": 7_000_000_000})
    reg = env.registry()
    # distinct cost ranks survive the round-trip into a TierRegistry, and the
    # cheapest-first ordering matches the envelope's tier order.
    expected = tuple(sorted((t.name for t in env.model_tiers),
                            key=lambda n: next(t.cost_rank for t in env.model_tiers if t.name == n)))
    assert reg.names() == expected


def test_to_dict_shape():
    d = portable_envelope(models={"tiny": 1_000_000_000}).to_dict()
    assert d["runtime"] == "android"
    assert d["local_model_count"] == 1
    assert d["protocol"] == PROTOCOL_VERSION
    assert "L5" in d["reachable_levels"]


# -- smoke --------------------------------------------------------------------

def test_smoke_passes():
    s = run_envelope_smoke()
    assert s["passed"], s["failures"]
    assert s["check_count"] >= 25
