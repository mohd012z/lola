"""P12 mobile-optimization tests — store pragmas, packed-graph integrity,
LRU hot cache, incremental reasoning, cognitive bytecode.
"""
import os
import tempfile

import pytest

from lola_mobile_opt import (
    MobileStore, pack_graph, unpack_graph, HotSkillCache,
    IncrementalReasoner, compile_skill_bytecode, fingerprint_query,
    run_mobile_opt_smoke,
)


# --- MobileStore ------------------------------------------------------------
def test_store_is_wal_and_normal_and_integer_ids():
    with tempfile.TemporaryDirectory() as d:
        s = MobileStore(os.path.join(d, "x.db"))
        assert s.journal_mode() == "wal"
        assert s.synchronous() == "NORMAL"
        sid = s.upsert_skill("power_diagnose", b"payload")
        assert isinstance(sid, int) and sid >= 1
        assert s.get_skill(sid) == "power_diagnose"
        assert s.get_payload(sid) == b"payload"
        s.close()


def test_store_upsert_same_name_same_id():
    with tempfile.TemporaryDirectory() as d:
        s = MobileStore(os.path.join(d, "x.db"))
        a = s.upsert_skill("power", b"A")
        b = s.upsert_skill("power", b"B")
        assert a == b
        assert s.get_payload(a) == b"B"
        assert s.count() == 1
        s.close()


def test_store_distinct_names_distinct_ids():
    with tempfile.TemporaryDirectory() as d:
        s = MobileStore(os.path.join(d, "x.db"))
        a = s.upsert_skill("a", b"1")
        b = s.upsert_skill("b", b"2")
        assert a != b
        assert s.count() == 2
        s.close()


# --- packed graph (binary LCF) ----------------------------------------------
def test_pack_round_trip_lossless():
    nodes = [("power_loss", True), ("breaker_state", "tripped"),
             ("ratio", 2.5), ("motor_powered", False)]
    edges = [(0, 1), (1, 2), (2, 3)]
    blob = pack_graph(nodes, edges)
    assert blob[:4] == b"LCPK"
    assert unpack_graph(blob) == (nodes, edges)


def test_pack_rejects_corruption():
    nodes = [("a", 1), ("b", "x")]
    edges = [(0, 1)]
    blob = pack_graph(nodes, edges)
    for i in range(len(blob)):
        b = bytearray(blob)
        b[i] ^= 0x01
        # the checksum is the last 4 bytes; mutating the body should break CRC,
        # mutating the CRC itself should break the check too.
        with pytest.raises(ValueError):
            unpack_graph(bytes(b))


def test_pack_rejects_bad_magic_and_too_short():
    with pytest.raises(ValueError):
        unpack_graph(b"XXXX" + b"\x01\x00\x00\x00\x00" + b"\x00" * 8)
    with pytest.raises(ValueError):
        unpack_graph(b"LCPK\x01")


def test_pack_empty_graph():
    blob = pack_graph([], [])
    assert unpack_graph(blob) == ([], [])


# --- hot skill cache ---------------------------------------------------------
def test_lru_eviction_and_hits():
    calls = []

    def _compile(k):
        calls.append(k)
        return f"c-{k}"

    c = HotSkillCache(capacity=2)
    c.get_or_compile("a", _compile)
    c.get_or_compile("b", _compile)
    c.get_or_compile("c", _compile)   # evicts a
    assert calls == ["a", "b", "c"]
    c.get_or_compile("b", _compile)   # hit
    c.get_or_compile("c", _compile)   # hit
    assert calls == ["a", "b", "c"]
    c.get_or_compile("a", _compile)   # miss (evicted) -> recompile
    assert calls == ["a", "b", "c", "a"]
    assert c.size() <= 2
    assert c.hits == 2


def test_lru_capacity_validated():
    with pytest.raises(ValueError):
        HotSkillCache(capacity=0)


def test_lru_recency_matters():
    calls = []

    def _compile(k):
        calls.append(k)
        return k

    c = HotSkillCache(capacity=2)
    c.get_or_compile("a", _compile)
    c.get_or_compile("b", _compile)
    c.get_or_compile("a", _compile)   # refresh a; now b is LRU
    c.get_or_compile("c", _compile)   # evicts b
    assert calls.count("b") == 1
    c.get_or_compile("b", _compile)   # miss (evicted)
    assert calls.count("b") == 2


# --- incremental reasoning ---------------------------------------------------
def test_same_logical_query_any_order_is_one_reason():
    reasons = []

    def _reason(q):
        reasons.append(q)
        return "r"

    r = IncrementalReasoner()
    r.ask({"goal": "g", "known": ["a", "b"]}, _reason)
    r.ask({"goal": "g", "known": ["b", "a"]}, _reason)
    r.ask({"known": ["a", "b"], "goal": "g"}, _reason)
    assert len(reasons) == 1
    assert r.hits == 2


def test_different_query_reasons_again():
    reasons = []

    def _reason(q):
        reasons.append(q)
        return "r"

    r = IncrementalReasoner()
    r.ask({"goal": "g", "known": ["a"]}, _reason)
    r.ask({"goal": "g2", "known": ["a"]}, _reason)
    assert len(reasons) == 2


def test_fingerprint_is_order_invariant():
    a = fingerprint_query({"goal": "g", "known": ["a", "b"]})
    b = fingerprint_query({"goal": "g", "known": ["b", "a"]})
    c = fingerprint_query({"goal": "g", "known": ["a"]})
    assert a.digest == b.digest
    assert a.digest != c.digest


# --- cognitive bytecode ------------------------------------------------------
def test_bytecode_compiles_p10_steps():
    steps = [
        {"kind": "check", "key": "breaker_state", "expected": "tripped"},
        {"kind": "diagnose", "value": "power: breaker_state=tripped"},
        {"kind": "recover", "value": "reseat_breaker"},
    ]
    prog = compile_skill_bytecode(steps)
    assert prog.to_bytes()[:4] == b"LBCO"
    assert prog.program == (
        "CHECK breaker_state = tripped",
        "DIAGNOSE power: breaker_state=tripped",
        "RECOVER reseat_breaker",
    )
    # deterministic
    assert compile_skill_bytecode(steps) == prog


def test_bytecode_rejects_unknown_kind():
    with pytest.raises(ValueError):
        compile_skill_bytecode([{"kind": "vibrate", "value": "nope"}])


# --- smoke -------------------------------------------------------------------
def test_smoke_all_green():
    sm = run_mobile_opt_smoke()
    assert sm["passed"] is True
    assert all(sm["scenarios"].values())
    assert sm["neural_calls"] == 0
    assert "P11" in sm["cognition_proven_by"]
