"""P11 learn-once/reuse proof tests — intelligence gate, non-vacuous training,
sealed reuse on an unseen set, and determinism.
"""
import pytest

from lola_learn_once import (
    IntelligenceGate, IntelligenceSealed, learn_once, reuse,
    run_learn_once_smoke, SealedArtifact,
)
from lola_knowledge_compiler import CandidateSkill


def _engine(wire):
    return "CLAIM: breaker tripped\nHYPOTHESIS: overload"


def _eps():
    return [
        {"episode_id": "e1", "outcome": "SUCCESS", "origin_domains": ("sensor",),
         "observations": {"power_loss": True, "breaker_state": "tripped", "motor_powered": False},
         "action": "reseat_breaker"},
        {"episode_id": "e2", "outcome": "SUCCESS", "origin_domains": ("sensor",),
         "observations": {"power_loss": True, "breaker_state": "tripped", "motor_powered": False},
         "action": "reseat_breaker"},
        {"episode_id": "e3", "outcome": "FAILED", "origin_domains": ("meter",),
         "observations": {"power_loss": True, "breaker_state": "ok", "motor_powered": False},
         "action": "swap_motor"},
    ]


def _unseen():
    return [
        {"scenario": {"domain": "power",
                      "observations": {"power_loss": True, "breaker_state": "tripped",
                                       "motor_powered": "UNKNOWN"}}, "expect": "applied"},
        {"scenario": {"domain": "power",
                      "observations": {"power_loss": True, "breaker_state": "closed"}},
         "expect": "declined"},
    ]


# --- intelligence gate ------------------------------------------------------
def test_gate_open_then_seal_disables_all_channels():
    g = IntelligenceGate()
    assert g.open("internet") and g.open("cloud") and g.open("gguf")
    g.seal()
    assert g.is_sealed()
    assert not g.open("internet") and not g.open("cloud") and not g.open("gguf")


def test_gate_record_counts_and_blocks_when_sealed():
    g = IntelligenceGate()
    g.record("cloud")
    assert g.calls["cloud"] == 1
    g.seal()
    with pytest.raises(IntelligenceSealed):
        g.record("cloud")
    assert g.calls["cloud"] == 1  # unchanged


def test_gate_unknown_channel_rejected():
    g = IntelligenceGate()
    with pytest.raises(ValueError):
        g.open("telepathy")
    with pytest.raises(ValueError):
        g.record("telepathy")


def test_gate_assert_sealed_raises_when_open():
    g = IntelligenceGate()
    with pytest.raises(RuntimeError):
        g.assert_sealed()
    g.seal()
    g.assert_sealed()  # no raise


# --- learn_once -------------------------------------------------------------
def test_learn_once_trains_with_intelligence_then_seals():
    g = IntelligenceGate()
    art = learn_once(_eps(), gate=g, engine=_engine, domain="power")
    assert isinstance(art, SealedArtifact)
    assert isinstance(art.skill, CandidateSkill)
    assert art.skill.status == "COMPILED"
    assert art.is_valid()
    # non-vacuous: at least one external-intelligence call in training
    assert art.training.neural_calls >= 1
    assert art.training.cloud_calls == 1
    assert g.is_sealed()


def test_learn_once_requires_open_gate():
    g = IntelligenceGate()
    g.seal()
    with pytest.raises(RuntimeError):
        learn_once(_eps(), gate=g, engine=_engine, domain="power")


def test_learn_once_records_cloud_not_internet_or_gguf():
    g = IntelligenceGate()
    learn_once(_eps(), gate=g, engine=_engine, domain="power")
    assert g.calls == {"internet": 0, "cloud": 1, "gguf": 0}


# --- reuse ------------------------------------------------------------------
def test_reuse_unseen_set_with_zero_intelligence():
    g = IntelligenceGate()
    art = learn_once(_eps(), gate=g, engine=_engine, domain="power")
    proof = reuse(art, _unseen(), gate=g)
    assert proof.passed is True
    assert proof.handled == proof.expected
    assert proof.reuse_neural_calls == 0
    assert proof.reuse_network_calls == 0
    assert proof.reuse_gguf_calls == 0
    assert g.calls == {"internet": 0, "cloud": 1, "gguf": 0}  # unchanged by reuse
    assert g.is_sealed()


def test_reuse_requires_sealed_gate():
    art = learn_once(_eps(), gate=IntelligenceGate(), engine=_engine, domain="power")
    # an open gate cannot be reused against
    open_gate = IntelligenceGate()
    with pytest.raises(RuntimeError):
        reuse(art, _unseen(), gate=open_gate)


def test_reuse_reports_each_unseen_outcome():
    g = IntelligenceGate()
    art = learn_once(_eps(), gate=g, engine=_engine, domain="power")
    proof = reuse(art, _unseen(), gate=g)
    reasons = {r["expect"]: r["reason"] for r in proof.results}
    assert reasons["applied"] == "applied"
    assert reasons["declined"] == "condition_not_met"


# --- the proof itself -------------------------------------------------------
def test_smoke_is_the_cognition_proof():
    sm = run_learn_once_smoke()
    assert sm["passed"] is True
    assert sm["cognition_proof"] == "first meaningful LOLA cognition proof"
    assert sm["training_neural_calls"] >= 1
    assert sm["reuse_neural_calls"] == 0
    assert sm["unseen_handled"].endswith("/3")
    assert sm["unseen_handled"].startswith("3")


def test_proof_is_deterministic():
    g1, g2 = IntelligenceGate(), IntelligenceGate()
    a1 = learn_once(_eps(), gate=g1, engine=_engine, domain="power")
    a2 = learn_once(_eps(), gate=g2, engine=_engine, domain="power")
    assert a1.skill == a2.skill
    assert reuse(a1, _unseen(), gate=g1) == reuse(a2, _unseen(), gate=g2)
