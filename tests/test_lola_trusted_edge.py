"""P8 trusted-edge tests — portable contracts + the security boundary.

The non-negotiable invariant: the server (remote agent) never modifies trusted
memory directly. It PROPOSES a CandidateIR; the phone fuses, admits, and alone
commits. These tests prove the boundary holds across authentication, provenance,
task binding, evidence grade, and direct-write refusal.
"""
import pytest

from lola_task_state import TaskState
from lola_candidate_ir import CandidateIR
from lola_trusted_edge import (
    EdgeAgent, TrustedMemory, trusted_edge_round_trip, run_trusted_edge_smoke,
)
from lola_epistemic_fuse import epistemic_fuse


EDGES = (
    EdgeAgent("edge-1", "edge", "tok-1", trust_class="TRUSTED", scope="power"),
    EdgeAgent("edge-cloud", "cloud", "tok-c", trust_class="TRUSTED", scope="power"),
)
SCOPES = frozenset({"power"})
NOW = 1000.0


def _task(**kw):
    base = dict(task_id="t1", goal="diagnose pump",
                required_capability="cognition.neural",
                known=("pump_abnormal",), unknown=("cause",), privacy="LOCAL_ONLY")
    base.update(kw)
    return TaskState(**base)


def _cand(cid="c1", tid="t1", status="VERIFIED_CLAIMED", evidence=("e_obs",), **p):
    prov = {"agent_id": "edge-1", "scope": "power"}
    prov.update(p.pop("provenance", {}))
    return CandidateIR(cid, tid, "breaker tripped", origin="EDGE", status=status,
                       evidence_refs=frozenset(evidence), provenance=prov, **p)


# --- TaskState / CandidateIR portable contracts --------------------------
def test_taskstate_round_trip_is_identity():
    ts = _task(context={"a": 1}, constraints={"max": 5})
    assert ts.round_trip() == ts
    assert TaskState.from_dict(ts.to_dict()) == ts


def test_taskstate_canonical_json_sorted():
    ts = _task(known=("b", "a"))
    ts2 = _task(known=("a", "b"))
    assert ts.to_json() == ts2.to_json()  # order-invariant


def test_taskstate_requires_core_fields():
    with pytest.raises(ValueError):
        TaskState.from_dict({"goal": "g", "required_capability": "c"})
    with pytest.raises(ValueError):
        TaskState(task_id="x", goal="", required_capability="c")
    with pytest.raises(ValueError):
        TaskState(task_id="x", goal="g", required_capability="c", privacy="SHOUT")
    with pytest.raises(ValueError):
        TaskState(task_id="x", goal="g", required_capability="c", proof_state="MAYBE")


def test_taskstate_frozensets_canonically_wrapped():
    ts = _task(hypotheses=("h1", "h2"))
    assert isinstance(ts.hypotheses, frozenset)
    assert ts.hypotheses == frozenset({"h1", "h2"})


def test_candidateir_round_trip_is_identity():
    c = _cand()
    assert c.round_trip() == c
    assert CandidateIR.from_dict(c.to_dict()) == c


def test_candidateir_asserts_verified_flag():
    assert _cand(status="VERIFIED_CLAIMED").asserts_verified is True
    assert _cand(status="PROPOSED").asserts_verified is False


def test_candidateir_validates_origin_status():
    with pytest.raises(ValueError):
        CandidateIR("c1", "t1", "claim", origin="MOON")
    with pytest.raises(ValueError):
        CandidateIR("c1", "t1", "claim", status="SUS")
    with pytest.raises(ValueError):
        CandidateIR("", "t1", "c")


# --- authentication + trust gate -----------------------------------------
def test_unauthenticated_edge_refused():
    r = trusted_edge_round_trip(task=_task(), edge_token="wrong", edges=EDGES,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES)
    assert r.status == "REFUSED_UNAUTHENTICATED"
    assert r.fuse is None and r.network_calls == 0


def test_untrusted_edge_refused():
    quar = (EdgeAgent("edge-q", "edge", "tok-q", trust_class="quarantine", scope="power"),)
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-q", edges=quar,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES)
    assert r.status == "REFUSED_UNTRUSTED"


def test_unavailable_edge_refused():
    down = (EdgeAgent("edge-d", "edge", "tok-d", trust_class="TRUSTED",
                      scope="power", status="DOWN"),)
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-d", edges=down,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES)
    assert r.status == "REFUSED_UNAVAILABLE"


# --- task + provenance binding -------------------------------------------
def test_task_mismatch_refused():
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(tid="OTHER"), now=NOW,
                                admitted_scopes=SCOPES)
    assert r.status == "REFUSED_TASK_MISMATCH"


def test_provenance_must_name_authenticated_edge():
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(provenance={"agent_id": "edge-cloud"}),
                                now=NOW, admitted_scopes=SCOPES)
    assert r.status == "REFUSED_PROVENANCE"


def test_bad_candidate_refused():
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: "not-a-candidate", now=NOW,
                                admitted_scopes=SCOPES)
    assert r.status == "REFUSED_BAD_CANDIDATE"


# --- the fuse: remote "verified" != local observed -----------------------
def test_verified_with_observation_admitted_and_phone_commits():
    committed = []
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES,
                                phone_commit=lambda cid, cl: committed.append((cid, cl)))
    assert r.status == "ADMITTED"
    assert r.fuse.result == "PASS"
    assert r.admission.trusted is True
    assert committed == [("c1", "breaker tripped")]


def test_verified_without_observation_cut_not_trusted():
    committed = []
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(evidence=()), now=NOW,
                                admitted_scopes=SCOPES,
                                phone_commit=lambda cid, cl: committed.append((cid, cl)))
    assert r.fuse.reason == "NO_EVIDENCE"
    assert r.fuse.result == "CUT"
    assert committed == []  # nothing trusted


def test_out_of_scope_candidate_quarantined():
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(provenance={"scope": "network"}),
                                now=NOW, admitted_scopes=SCOPES)
    assert r.status == "QUARANTINED"
    assert r.admission.trusted is False


def test_proposed_candidate_carries_back_unverified():
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(status="PROPOSED"), now=NOW,
                                admitted_scopes=SCOPES)
    assert r.status == "UNVERIFIED"
    assert r.admission.trusted is False


# --- the boundary: remote never writes trusted memory directly -----------
def test_remote_direct_write_refused_phone_alone_commits():
    mem = TrustedMemory(entries=())
    committed = []
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES, trusted_memory=mem,
                                phone_commit=lambda cid, cl: committed.append((cid, cl)),
                                remote_writes=("c1",))
    assert r.remote_writes_refused is True
    assert r.trusted_memory_writes == ("c1",)  # the refused write, recorded
    assert committed == [("c1", "breaker tripped")]  # phone committed the admitted claim


def test_remote_direct_write_does_not_mutate_memory_when_not_admitted():
    mem = TrustedMemory(entries=())
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(evidence=()), now=NOW,
                                admitted_scopes=SCOPES, trusted_memory=mem,
                                remote_writes=("c1",))
    assert mem.get("c1") is None  # the remote's write never landed; not admitted
    assert r.remote_writes_refused is True


def test_no_phone_commit_no_trusted_mutation():
    mem = TrustedMemory(entries=())
    r = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES, trusted_memory=mem)
    # admitted, but no commit seam -> the phone did not write
    assert r.status == "ADMITTED"
    assert mem.get("c1") is None


# --- determinism + smoke --------------------------------------------------
def test_round_trip_is_deterministic():
    a = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES)
    b = trusted_edge_round_trip(task=_task(), edge_token="tok-1", edges=EDGES,
                                remote_agent=lambda d: _cand(), now=NOW,
                                admitted_scopes=SCOPES)
    assert a == b


def test_smoke_battery_all_green_and_sovereign():
    sm = run_trusted_edge_smoke()
    assert sm["passed"] is True
    assert all(sm["scenarios"].values())
    assert sm["network_calls"] == 0 and sm["neural_calls"] == 0
    assert "server never modifies trusted memory directly" in sm["boundary"]
