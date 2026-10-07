"""P9 neural-fallback tests — GapPackage contract, tiny encoder, budgets,
prose -> CandidateIR normalization, and the "engine sees only the package"
boundary.
"""
import pytest

from lola_gap_package import GapPackage
from lola_tiny_encoder import encode_gap_package
from lola_neural_fallback import (
    neural_fallback, normalize_prose, NeuralBudgets,
)
from lola_candidate_ir import CandidateIR


def _gp(**kw):
    base = dict(goal="diagnose pump", known=("pump_abnormal",),
                unknown=("cause",), constraints={"max_retries": 1},
                evidence=("e1",), failed_attempts=("f1",),
                requested_capability="generate_causal_hypotheses", number=3)
    base.update(kw)
    return GapPackage(**base)


PROSE = ("CLAIM: breaker tripped\n"
         "HYPOTHESIS: overload\n"
         "HYPOTHESIS: loose connection\n"
         "ACTION: inspect breaker\n"
         "ASSUMPTION: meter is current")


# --- GapPackage contract --------------------------------------------------
def test_gappackage_round_trip_identity():
    gp = _gp()
    assert gp.round_trip() == gp
    assert GapPackage.from_dict(gp.to_dict()) == gp


def test_gappackage_canonical_json_order_invariant():
    assert _gp(known=("b", "a"), unknown=("z", "y")).to_json() == \
        _gp(known=("a", "b"), unknown=("y", "z")).to_json()


def test_gappackage_validates():
    with pytest.raises(ValueError):
        GapPackage(goal="")
    with pytest.raises(ValueError):
        _gp(number=0)
    with pytest.raises(ValueError):
        _gp(requested_capability="Not Dotted")
    with pytest.raises(ValueError):
        GapPackage.from_dict({})


# --- tiny encoder ----------------------------------------------------------
def test_encoder_produces_deterministic_measures():
    a = encode_gap_package(_gp())
    b = encode_gap_package(_gp())
    assert a == b
    assert a.tokens > 0 and a.latency_ms > 0 and a.ram_bytes > 0 and a.energy_joules > 0


def test_encoder_bounded_truncation():
    out = encode_gap_package(_gp(), max_tokens=2)
    assert out.truncated is True
    assert out.tokens == 2


def test_encoder_monotone_in_content():
    big = encode_gap_package(_gp(known=tuple(f"k{i}" for i in range(10)),
                                  evidence=tuple(f"e{i}" for i in range(10))))
    small = encode_gap_package(_gp())
    assert big.tokens > small.tokens


# --- prose -> CandidateIR (section 31) -------------------------------------
def test_normalize_extracts_all_structured_fields():
    c = normalize_prose(PROSE, task_id="gap-1")
    assert c.claim == "breaker tripped"
    assert c.provenance["hypotheses"] == ("overload", "loose connection")
    assert c.provenance["suggested_actions"] == ("inspect breaker",)
    assert c.provenance["assumptions"] == ("meter is current",)
    assert c.provenance["prose_discarded"] is True
    assert c.evidence_refs == frozenset()  # prose is not yet evidence


def test_normalize_unparseable_becomes_refuted_not_lost():
    c = normalize_prose("just some prose", task_id="gap-2")
    assert c.status == "REFUTED"
    assert c.claim == "just some prose"


# --- budgets + the package-only boundary ------------------------------------
def test_engine_receives_only_canonical_package():
    seen = []

    def engine(wire):
        seen.append(wire)
        return "CLAIM: x"

    gp = _gp()
    neural_fallback(gp, engine=engine, budgets=NeuralBudgets(max_external_calls=1),
                    task_id="gap-3")
    assert seen == [gp.to_dict()]
    # nothing extra leaks in (no reasoning state, no memory)
    assert set(seen[0]) == {"goal", "known", "unknown", "constraints", "evidence",
                            "failed_attempts", "requested_capability", "number"}


def test_budget_zero_fails_closed_no_call():
    never = []
    res = neural_fallback(_gp(), engine=lambda w: (never.append(w), "CLAIM: x")[1],
                          budgets=NeuralBudgets(max_external_calls=0),
                          task_id="gap-4")
    assert res.status == "BUDGET_EXHAUSTED"
    assert never == []
    assert res.measures["neural_calls"] == 0
    assert res.candidate is None


def test_budget_negative_invalid():
    with pytest.raises(ValueError):
        NeuralBudgets(max_external_calls=-1)


def test_engine_error_fail_closed():
    def boom(w):
        raise RuntimeError("down")
    res = neural_fallback(_gp(), engine=boom,
                          budgets=NeuralBudgets(max_external_calls=1), task_id="gap-5")
    assert res.status == "ENGINE_ERROR"
    assert res.candidate is None
    assert res.measures["neural_calls"] == 1


def test_fallback_result_discards_raw_prose():
    res = neural_fallback(_gp(), engine=lambda w: PROSE,
                          budgets=NeuralBudgets(max_external_calls=1), task_id="gap-6")
    assert res.raw_prose is None
    # the reasoning path carries structured fields only
    assert "claim:breaker tripped" in res.reasoning_path
    assert not any("CLAIM:" in r for r in res.reasoning_path)


def test_fallback_deterministic():
    a = neural_fallback(_gp(), engine=lambda w: PROSE,
                        budgets=NeuralBudgets(max_external_calls=1), task_id="gap-7")
    b = neural_fallback(_gp(), engine=lambda w: PROSE,
                        budgets=NeuralBudgets(max_external_calls=1), task_id="gap-7")
    assert a == b


def test_candidate_is_wire_round_trippable():
    res = neural_fallback(_gp(), engine=lambda w: PROSE,
                          budgets=NeuralBudgets(max_external_calls=1), task_id="gap-8")
    assert isinstance(res.candidate, CandidateIR)
    assert res.candidate.round_trip() == res.candidate
