"""P13 live-knowledge tests — the internet as external live memory with a
hard boundary: trusted claims -> validated knowledge, weak sources ->
hypotheses, stale/wrong-version -> quarantined, sealed gate -> no internet,
and NOTHING is ever written directly into LCF.
"""
import pytest

from lola_live_knowledge import (
    LiveKnowledgeRequest, SourceRegistry, SourceEndpoint, RawDocument,
    ExtractedClaim, run_pipeline, run_live_knowledge_smoke,
)
from lola_learn_once import IntelligenceGate


def _doc(source, cls, version, rev, claims):
    return RawDocument(source, cls, version, rev, tuple(claims))


def _claim(cid, stmt, fields, rev, version, ev, src):
    return ExtractedClaim(cid, stmt, tuple(fields), rev, version, tuple(ev), src)


def _reg(*eps):
    return SourceRegistry(tuple(eps))


# --- request contract (section 22: precise-target, not 'search the web') -----
def test_request_requires_scope_and_budget():
    with pytest.raises(ValueError):
        LiveKnowledgeRequest("t", scope="")
    with pytest.raises(ValueError):
        LiveKnowledgeRequest("t", scope="s", max_fetches=0)


def test_request_is_precise_target():
    r = LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", required_fields=("fault_definition",))
    assert r.version_constraint == "6"
    assert r.required_fields == ("fault_definition",)


# --- registry / source router ------------------------------------------------
def test_registry_rejects_unknown_class_and_dupes():
    with pytest.raises(ValueError):
        _reg(SourceEndpoint("a", "hologram", "x"))
    with pytest.raises(ValueError):
        _reg(SourceEndpoint("a", "ai", "x"), SourceEndpoint("a", "ai", "y"))


def test_router_preferred_first_then_trust_rank():
    reg = _reg(
        SourceEndpoint("ai", "ai", "a"),
        SourceEndpoint("blog", "general_web", "b"),
        SourceEndpoint("official", "official_doc", "o"),
        SourceEndpoint("research", "research", "r"),
    )
    pref = reg.route(LiveKnowledgeRequest("x", scope="s", preferred_class="general_web"))
    assert [e.name for e in pref] == ["blog", "official", "research", "ai"]
    nopref = reg.route(LiveKnowledgeRequest("x", scope="s"))
    assert [e.name for e in nopref] == ["official", "research", "blog", "ai"]


# --- the pipeline: boundary semantics ----------------------------------------
def _fetch_map(**docs):
    def fetch(endpoint, request):
        return docs.get(endpoint.name)
    return fetch


def test_trusted_doc_validated_not_direct_write():
    reg = _reg(SourceEndpoint("official", "official_doc", "o"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", required_fields=("fault_definition",)),
        reg, _fetch_map(official=_doc("mfr", "official_doc", "6.2", 2000.0,
                                      [_claim("c", "overload", ("fault_definition",), 2000.0, "6.2",
                                              ("e1",), "mfr")])),
        gate=g, now=2100.0)
    assert len(r["validated"]) == 1
    assert r["validated"][0]["status"] == "VALIDATED_KNOWLEDGE"
    assert r["validated"][0]["scope"] == "power"
    assert g.calls["internet"] == 1
    assert r["network_calls"] == 1
    assert r["lcf_written_directly"] is False
    assert r["hypotheses"] == []


def test_weak_sources_never_validate():
    reg = _reg(SourceEndpoint("blog", "general_web", "b"),
               SourceEndpoint("ai", "ai", "a"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="general_web",
                             required_fields=("fault_definition",)),
        reg, _fetch_map(
            blog=_doc("blog", "general_web", "6.2", 2000.0,
                      [_claim("cb", "maybe overload", ("fault_definition",), 2000.0, "6.2",
                              ("eb",), "blog")]),
            ai=_doc("ai", "ai", "6.2", 2000.0,
                    [_claim("ca", "overload likely", ("fault_definition",), 2000.0, "6.2",
                            ("ea",), "ai")])),
        gate=g, now=2100.0)
    assert r["validated"] == []
    assert {h["source_class"] for h in r["hypotheses"]} == {"general_web", "ai"}
    assert all(h["status"] == "HYPOTHESIS" for h in r["hypotheses"])


def test_version_mismatch_quarantined():
    reg = _reg(SourceEndpoint("official_v5", "official_doc", "v5"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6"),
        reg, _fetch_map(official_v5=_doc("mfr5", "official_doc", "5.9", 1900.0,
                                         [_claim("c", "short", ("fault_definition",), 1900.0, "5.9",
                                                 ("e",), "mfr5")])),
        gate=g, now=2100.0)
    assert r["validated"] == []
    assert "VERSION_MISMATCH" in r["quarantined"][0]["reasons"]


def test_revision_stale_quarantined():
    reg = _reg(SourceEndpoint("stale", "official_doc", "s"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", min_revision_epoch=1500.0),
        reg, _fetch_map(stale=_doc("mfr", "official_doc", "6.0", 1200.0,
                                   [_claim("c", "overload", ("fault_definition",), 1200.0, "6.0",
                                           ("e",), "mfr")])),
        gate=g, now=2100.0)
    assert r["validated"] == []
    assert "REVISION_STALE" in r["quarantined"][0]["reasons"]


def test_missing_required_field_quarantined():
    reg = _reg(SourceEndpoint("official", "official_doc", "o"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6",
                             required_fields=("fault_definition", "revision_date")),
        reg, _fetch_map(official=_doc("mfr", "official_doc", "6.2", 2000.0,
                                      [_claim("c", "overload", ("fault_definition",), 2000.0, "6.2",
                                              ("e",), "mfr")])),
        gate=g, now=2100.0)
    assert r["validated"] == []
    assert "MISSING_REQUIRED_FIELDS" in r["quarantined"][0]["reasons"]


def test_class_mismatch_quarantined():
    # endpoint declares official_doc but the document arrives as general_web
    reg = _reg(SourceEndpoint("official", "official_doc", "o"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6"),
        reg, _fetch_map(official=_doc("mfr", "general_web", "6.2", 2000.0,
                                      [_claim("c", "overload", (), 2000.0, "6.2", ("e",), "mfr")])),
        gate=g, now=2100.0)
    assert "CLASS_MISMATCH" in r["quarantined"][0]["reasons"]
    assert r["validated"] == []


# --- the P11 gate is the internet channel ------------------------------------
def test_sealed_gate_means_no_internet():
    reg = _reg(SourceEndpoint("official", "official_doc", "o"))
    g = IntelligenceGate()
    g.seal()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc"),
        reg, _fetch_map(official=_doc("mfr", "official_doc", "6.2", 2000.0,
                                      [_claim("c", "overload", ("fault_definition",), 2000.0, "6.2",
                                              ("e",), "mfr")])),
        gate=g, now=2100.0)
    assert r["status"] == "GATE_SEALED"
    assert r["fetches"] == 0 and r["network_calls"] == 0
    assert g.calls["internet"] == 0
    assert r["validated"] == []


def test_each_fetch_is_counted_and_budget_bounded():
    reg = _reg(SourceEndpoint("e1", "official_doc", "a"),
               SourceEndpoint("e2", "official_doc", "b"),
               SourceEndpoint("e3", "official_doc", "c"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             max_fetches=2),
        reg, _fetch_map(e1=None, e2=None, e3=None), gate=g, now=2100.0)
    assert r["network_calls"] == g.calls["internet"]
    # None fetches do not consume the budget; all three endpoints are tried
    assert r["fetches"] == 0
    # two trace entries per endpoint ('fetch' + 'empty'), three endpoints
    assert len(r["routing_trace"]) == 6
    assert r["routing_trace"][::2] == ["e1: fetch", "e2: fetch", "e3: fetch"]


def test_first_validated_document_stops_retrieval():
    reg = _reg(SourceEndpoint("official", "official_doc", "o"),
               SourceEndpoint("blog", "general_web", "b"))
    g = IntelligenceGate()
    r = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", required_fields=("fault_definition",)),
        reg, _fetch_map(
            official=_doc("mfr", "official_doc", "6.2", 2000.0,
                          [_claim("c", "overload", ("fault_definition",), 2000.0, "6.2",
                                  ("e",), "mfr")]),
            blog=_doc("blog", "general_web", "6.2", 2000.0,
                      [_claim("cb", "maybe", ("fault_definition",), 2000.0, "6.2",
                              ("eb",), "blog")])),
        gate=g, now=2100.0)
    assert g.calls["internet"] == 1  # stopped after the official (preferred) hit
    assert "BUDGET" not in "".join(r["routing_trace"])


def test_routing_trace_is_recorded_and_deterministic():
    reg = _reg(SourceEndpoint("official", "official_doc", "o"))
    req = LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                               version_constraint="6")
    ra = run_pipeline(req, reg, _fetch_map(official=_doc("mfr", "official_doc", "7.0", 2000.0, [])),
                      gate=IntelligenceGate(), now=2100.0)
    rb = run_pipeline(req, reg, _fetch_map(official=_doc("mfr", "official_doc", "7.0", 2000.0, [])),
                      gate=IntelligenceGate(), now=2100.0)
    assert ra["routing_trace"] == rb["routing_trace"]
    assert ra == rb
    assert any("VERSION_MISMATCH" in t for t in ra["routing_trace"])


# --- smoke -------------------------------------------------------------------
def test_smoke_all_green():
    sm = run_live_knowledge_smoke()
    assert sm["passed"] is True
    assert all(sm["scenarios"].values())
    assert sm["lcf_written_directly"] is False
    assert sm["neural_calls"] == 0
