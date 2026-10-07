"""P13 — internet live knowledge (thread: S4 'Internet teacher', section 9,
sections 21-23 of the revised architecture).

The internet becomes **external live memory**, not a tool — and it is wired
in with a hard boundary:

    INTERNET -> UNTRUSTED DATA -> REVALIDATION -> CANDIDATE KNOWLEDGE
              -> (P6 admission + epistemic fuse) -> ACTIVE WORKSPACE

The internet **never writes directly into LCF**. It retrieves; the P6
admission gate (temporal validity, scope, lineage independence, conditional
contradiction, epistemic fuse) decides what may even be *candidate*
knowledge, and only verified, in-scope, non-stale claims from TRUSTED source
classes reach 'validated'. Weak classes (general web, AI) can produce
**hypotheses** — never validated knowledge — because their claims are not
verified by construction.

Internet access is the P11 `IntelligenceGate` 'internet' channel: every
fetch is COUNTED while the gate is open; a sealed gate (learning-off mode)
means zero fetches, zero candidates — the S4 pipeline respects the same
physical/logical disable as P11.

A retrieval request is a **precise-target callback** (section 22): it states
the knowledge gap, the preferred source class, a version constraint, and the
required fields — not "search the internet about X".

Deterministic, stdlib-only. The network is a CALLER-PROVIDED seam
(`fetch(endpoint, request) -> RawDocument | None`) — no real HTTP. Trust,
version, revision-time, scope, lineage, and contradiction rules are pure
logic over that seam, so the whole pipeline is testable offline.
"""
from __future__ import annotations
import re
from dataclasses import dataclass, field
from typing import Callable, Iterable, Mapping

from lola_learn_once import IntelligenceGate
from lola_immunity_admission import admit_external_claim, ExternalClaim
from lola_evidence_lineage import EvidenceLineageGraph, EvidenceNode


# --- source trust model ------------------------------------------------------
# Trust classes: the internet is UNTRUSTED data; only these classes can carry
# VERIFIED claims (their documents are citable primary material). Everything
# else is a hypothesis source — useful, never trusted.
_TRUSTED_CLASSES = frozenset({"official_doc", "research", "primary_source"})
_RANK = {"official_doc": 0, "primary_source": 1, "research": 2,
         "trusted_secondary": 3, "general_web": 4, "ai": 5}


@dataclass(frozen=True)
class SourceEndpoint:
    name: str                       # stable id, e.g. 'official'
    source_class: str               # official_doc | research | ... (see _RANK)
    endpoint: str                   # logical endpoint (URL-like, never fetched here)


class SourceRegistry:
    """The SOURCE ROUTER (S4): orders endpoints for a request.

    Preferred class first (exact match), then trust rank ascending, then
    name — fully deterministic.
    """

    def __init__(self, endpoints: Iterable[SourceEndpoint]) -> None:
        eps = tuple(endpoints)
        names = {e.name for e in eps}
        if len(names) != len(eps):
            raise ValueError("duplicate source endpoint names")
        for e in eps:
            if e.source_class not in _RANK:
                raise ValueError(f"unknown source class {e.source_class!r}")
        self._endpoints = eps

    def endpoints(self) -> tuple[SourceEndpoint, ...]:
        return self._endpoints

    def route(self, request: "LiveKnowledgeRequest") -> tuple[SourceEndpoint, ...]:
        def key(e: SourceEndpoint):
            pref = 0 if (request.preferred_class and e.source_class == request.preferred_class) else 1
            return (pref, _RANK[e.source_class], e.name)
        return tuple(sorted(self._endpoints, key=key))


# --- precise-target request (section 22) -------------------------------------
@dataclass(frozen=True)
class LiveKnowledgeRequest:
    """A narrow, precise-target retrieval callback — not 'search the web'."""
    topic: str
    scope: str                                  # admitted scope (P6 scope binding)
    preferred_class: str | None = None          # e.g. 'official_doc'
    version_constraint: str | None = None       # e.g. '6' -> doc version must start with '6'
    required_fields: tuple[str, ...] = ()       # e.g. ('fault_definition',)
    min_revision_epoch: float | None = None     # freshness floor (revision time)
    max_fetches: int = 4                        # bounded retrieval
    admitted_scopes: frozenset[str] = field(default_factory=frozenset)
    allow_unscoped: bool = False

    def __post_init__(self) -> None:
        if not self.scope:
            raise ValueError("a live-knowledge request must bind a scope")
        if self.max_fetches < 1:
            raise ValueError("max_fetches must be >= 1")


# --- retrieved data (the UNTRUSTED side of the boundary) ----------------------
@dataclass(frozen=True)
class ExtractedClaim:
    """CLAIM EXTRACTION from a raw document: a claim + its cited evidence."""
    claim_id: str
    statement: str
    required_fields_present: tuple[str, ...]
    revision_epoch: float
    version: str
    evidence_ids: tuple[str, ...]          # citations within the document
    source_name: str                        # the independent root this came from


@dataclass(frozen=True)
class RawDocument:
    """What a fetch returns. UNTRUSTED until it survives revalidation."""
    source_name: str
    source_class: str
    version: str
    revision_epoch: float
    claims: tuple[ExtractedClaim, ...]


# --- the pipeline ------------------------------------------------------------
def _version_ok(doc_version: str, constraint: str | None) -> bool:
    if constraint is None:
        return True
    return doc_version.startswith(constraint)


def run_pipeline(
    request: LiveKnowledgeRequest,
    registry: SourceRegistry,
    fetch: Callable[[SourceEndpoint, LiveKnowledgeRequest], RawDocument | None],
    *,
    gate: IntelligenceGate,
    now: float,
) -> dict:
    """gap -> SOURCE ROUTER -> RETRIEVE -> ISOLATE -> CLAIM EXTRACTION ->
    REVALIDATE (P6 admission + fuse) -> validated / hypotheses / quarantined.

    `fetch` is the internet seam: it either returns a RawDocument or None
    (endpoint unreachable / nothing found). Every successful fetch records
    one use of the gate's 'internet' channel (counted; sealed -> raises).
    """
    if gate.is_sealed():
        return {"status": "GATE_SEALED", "validated": [], "hypotheses": [],
                "quarantined": [], "fetches": 0, "network_calls": 0,
                "routing_trace": [], "lcf_written_directly": False}

    order = registry.route(request)
    routing_trace: list[str] = []
    validated: list[dict] = []
    hypotheses: list[dict] = []
    quarantined: list[dict] = []
    fetches = 0
    docs_seen: list[RawDocument] = []
    stopped = False

    for endpoint in order:
        if stopped:
            break
        if fetches >= request.max_fetches:
            routing_trace.append(f"{endpoint.name}: BUDGET")
            continue
        # RETRIEVE — counted on the P11 internet channel (sealed would have
        # returned above; a channel going off mid-run is a hard stop)
        gate.assert_open("internet")
        routing_trace.append(f"{endpoint.name}: fetch")
        try:
            doc = fetch(endpoint, request)
        except Exception:
            routing_trace.append(f"{endpoint.name}: error")
            continue
        if doc is None:
            routing_trace.append(f"{endpoint.name}: empty")
            continue
        fetches += 1
        gate.record("internet")
        docs_seen.append(doc)

        # ISOLATE: a document whose class is not what the request wanted is
        # not a stop, but a document that fails the hard filters below is
        # quarantined and its claims are not trusted.
        if doc.source_class != endpoint.source_class:
            routing_trace.append(f"{endpoint.name}: class_mismatch")
            quarantined.append({"endpoint": endpoint.name,
                                "reasons": ("CLASS_MISMATCH",)})
            continue

        doc_reasons = []
        if not _version_ok(doc.version, request.version_constraint):
            doc_reasons.append("VERSION_MISMATCH")
        if request.min_revision_epoch is not None and doc.revision_epoch < request.min_revision_epoch:
            doc_reasons.append("REVISION_STALE")
        if doc_reasons:
            routing_trace.append(f"{endpoint.name}: {'+'.join(doc_reasons)}")
            for c in doc.claims:
                quarantined.append({"endpoint": endpoint.name, "claim": c.claim_id,
                                    "statement": c.statement, "reasons": tuple(doc_reasons)})
            continue
        routing_trace.append(f"{endpoint.name}: ok")

        # CLAIM EXTRACTION -> REVALIDATE: each claim through the P6 gate.
        verified_by_construction = doc.source_class in _TRUSTED_CLASSES
        # The fetched document is the claim's independent ROOT (one source).
        # Citations inside the document (c.evidence_ids) are part of that root
        # — provenance metadata, not independent origins (P6 lineage rule).
        for c in doc.claims:
            missing = [f for f in request.required_fields
                       if f not in c.required_fields_present]
            if missing:
                quarantined.append({"endpoint": endpoint.name, "claim": c.claim_id,
                                    "statement": c.statement,
                                    "reasons": ("MISSING_REQUIRED_FIELDS",)
                                    + tuple(missing)})
                continue
            doc_root = "doc-" + endpoint.name
            claim = ExternalClaim(
                claim_id=c.claim_id, source_domain=c.source_name,
                evidence_ids=(doc_root,), observation_evidence_ids=(doc_root,),
                verified=verified_by_construction, scope=request.scope,
                valid_until=None)
            res = admit_external_claim(
                claim, now=now,
                admitted_scopes=request.admitted_scopes or frozenset({request.scope}),
                lineage=None, allow_unscoped=request.allow_unscoped,
                min_independent_origins=1)
            evidence = (doc_root, *c.evidence_ids)
            if res.status == "ADMITTED":
                validated.append({
                    "claim_id": c.claim_id, "statement": c.statement,
                    "source": endpoint.name, "source_class": doc.source_class,
                    "version": doc.version, "revision_epoch": doc.revision_epoch,
                    "scope": request.scope, "evidence": list(evidence),
                    "status": "VALIDATED_KNOWLEDGE"})
            elif res.status == "UNVERIFIED":
                hypotheses.append({
                    "claim_id": c.claim_id, "statement": c.statement,
                    "source": endpoint.name, "source_class": doc.source_class,
                    "scope": request.scope, "evidence": list(evidence),
                    "status": "HYPOTHESIS"})
            else:
                quarantined.append({"endpoint": endpoint.name, "claim": c.claim_id,
                                    "statement": c.statement,
                                    "reasons": res.reasons})

        # the request is satisfied: stop after the first validated document
        if validated:
            stopped = True

    return {
        "status": "OK",
        "validated": validated,
        "hypotheses": hypotheses,
        "quarantined": quarantined,
        "fetches": fetches,
        "network_calls": gate.calls["internet"],
        "routing_trace": routing_trace,
        # the hard boundary, stated as fact: this pipeline never writes LCF —
        # it returns CANDIDATE knowledge; only a downstream, gated commit may
        # persist it.
        "lcf_written_directly": False,
    }


# --- smoke battery -----------------------------------------------------------
def run_live_knowledge_smoke() -> dict:
    """Scenario battery: the internet is external live memory with a hard
    boundary — trusted claims become validated knowledge, weak sources become
    hypotheses, stale/wrong-version data is quarantined, a sealed gate means
    no internet at all, and nothing is ever written directly to LCF."""
    from lola_immunity_admission import Contradiction  # noqa: F401 (boundary intact)

    def docs_for(name):
        docs = {
            "official": RawDocument(
                "manufacturer", "official_doc", "6.2", 2000.0,
                (ExtractedClaim("c-f07", "F07 means overload",
                                ("fault_definition", "conditions"), 2000.0, "6.2",
                                ("ev-doc-1",), "manufacturer"),)),
            "official_v5": RawDocument(
                "manufacturer-v5", "official_doc", "5.9", 1900.0,
                (ExtractedClaim("c-old", "F07 means short (v5)",
                                ("fault_definition",), 1900.0, "5.9",
                                ("ev-doc-2",), "manufacturer-v5"),)),
            "stale": RawDocument(
                "manufacturer-stale", "official_doc", "6.0", 1200.0,
                (ExtractedClaim("c-stale", "F07 means overload (stale)",
                                ("fault_definition",), 1200.0, "6.0",
                                ("ev-doc-3",), "manufacturer-stale"),)),
            "blog": RawDocument(
                "vendor-blog", "general_web", "6.2", 2000.0,
                (ExtractedClaim("c-blog", "F07 is probably overload",
                                ("fault_definition",), 2000.0, "6.2",
                                ("ev-blog",), "vendor-blog"),)),
            "ai": RawDocument(
                "cloud-ai", "ai", "6.2", 2000.0,
                (ExtractedClaim("c-ai", "F07: overload most likely",
                                ("fault_definition",), 2000.0, "6.2",
                                ("ev-ai",), "cloud-ai"),)),
            "empty": None,
        }
        return lambda endpoint, request: docs.get(endpoint.name)

    reg = SourceRegistry((
        SourceEndpoint("official", "official_doc", "docs.manufacturer.example"),
        SourceEndpoint("blog", "general_web", "blog.example"),
        SourceEndpoint("ai", "ai", "ai.example"),
    ))

    # 1. trusted official doc, right version -> VALIDATED, not direct write
    g = IntelligenceGate()
    r1 = run_pipeline(
        LiveKnowledgeRequest("F07 fault meaning", scope="power",
                             preferred_class="official_doc", version_constraint="6",
                             required_fields=("fault_definition",)),
        reg, docs_for("official"), gate=g, now=2100.0)
    s1 = (len(r1["validated"]) == 1 and r1["validated"][0]["status"] == "VALIDATED_KNOWLEDGE"
          and g.calls["internet"] == 1 and r1["lcf_written_directly"] is False
          and r1["hypotheses"] == [])

    # 2. weak sources (web/AI) -> HYPOTHESES, never validated. Registry holds
    #    ONLY weak endpoints (a trusted one would legitimately validate).
    reg_weak = SourceRegistry((
        SourceEndpoint("blog", "general_web", "blog.example"),
        SourceEndpoint("ai", "ai", "ai.example"),
    ))
    g2 = IntelligenceGate()
    r2 = run_pipeline(
        LiveKnowledgeRequest("F07 fault meaning", scope="power",
                             preferred_class="general_web",
                             required_fields=("fault_definition",)),
        reg_weak, docs_for("blog"), gate=g2, now=2100.0)
    s2 = (r2["validated"] == [] and len(r2["hypotheses"]) == 2
          and all(h["status"] == "HYPOTHESIS" for h in r2["hypotheses"])
          and {h["source_class"] for h in r2["hypotheses"]} == {"general_web", "ai"})

    # 3. version mismatch -> quarantined (the v5 doc when '6' is required)
    reg_v5 = SourceRegistry((SourceEndpoint("official_v5", "official_doc", "v5.example"),))
    g3 = IntelligenceGate()
    r3 = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6"),
        reg_v5, docs_for("official_v5"), gate=g3, now=2100.0)
    s3 = (r3["validated"] == [] and len(r3["quarantined"]) == 1
          and "VERSION_MISMATCH" in r3["quarantined"][0]["reasons"])

    # 4. revision floor -> quarantined REVISION_STALE
    reg_stale = SourceRegistry((SourceEndpoint("stale", "official_doc", "stale.example"),))
    g4 = IntelligenceGate()
    r4 = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", min_revision_epoch=1500.0),
        reg_stale, docs_for("stale"), gate=g4, now=2100.0)
    s4 = (r4["validated"] == [] and len(r4["quarantined"]) == 1
          and "REVISION_STALE" in r4["quarantined"][0]["reasons"])

    # 5. sealed gate -> no fetch at all
    g5 = IntelligenceGate()
    g5.seal()
    r5 = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc"),
        reg, docs_for("official"), gate=g5, now=2100.0)
    s5 = (r5["status"] == "GATE_SEALED" and r5["fetches"] == 0
          and g5.calls["internet"] == 0 and r5["validated"] == [])

    # 6. router: preferred first, then trust rank, deterministic
    reg6 = SourceRegistry((
        SourceEndpoint("ai", "ai", "a"),
        SourceEndpoint("blog", "general_web", "b"),
        SourceEndpoint("official", "official_doc", "o"),
    ))
    r6a = reg6.route(LiveKnowledgeRequest("x", scope="s", preferred_class="general_web"))
    r6b = reg6.route(LiveKnowledgeRequest("x", scope="s"))
    s6 = ([e.name for e in r6a] == ["blog", "official", "ai"]
          and [e.name for e in r6b] == ["official", "blog", "ai"])

    # 7. missing required field -> quarantined (the blog lacks 'conditions')
    reg7 = SourceRegistry((SourceEndpoint("official", "official_doc", "o"),))
    g7 = IntelligenceGate()
    r7 = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6",
                             required_fields=("fault_definition", "conditions", "revision_date")),
        reg7, docs_for("official"), gate=g7, now=2100.0)
    s7 = (r7["validated"] == [] and len(r7["quarantined"]) == 1
          and "MISSING_REQUIRED_FIELDS" in r7["quarantined"][0]["reasons"])

    # 8. determinism
    g8a = IntelligenceGate()
    g8b = IntelligenceGate()
    ra = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", required_fields=("fault_definition",)),
        reg, docs_for("official"), gate=g8a, now=2100.0)
    rb = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", required_fields=("fault_definition",)),
        reg, docs_for("official"), gate=g8b, now=2100.0)
    s8 = (ra == rb)

    # 9. fetch budget respected (empty endpoints consume budget but never exceed)
    reg9 = SourceRegistry((
        SourceEndpoint("empty", "official_doc", "e1"),
        SourceEndpoint("official", "official_doc", "o"),
    ))
    g9 = IntelligenceGate()
    r9 = run_pipeline(
        LiveKnowledgeRequest("F07", scope="power", preferred_class="official_doc",
                             version_constraint="6", max_fetches=1),
        reg9, docs_for("official"), gate=g9, now=2100.0)
    s9 = (r9["fetches"] <= 1 and r9["network_calls"] == r9["fetches"])

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8, s9])
    return {
        "passed": passed,
        "mode": "P13-LIVE-KNOWLEDGE",
        "scenarios": {
            "trusted_doc_validated_not_direct_write": s1,
            "weak_sources_hypotheses_only": s2,
            "version_mismatch_quarantined": s3,
            "revision_stale_quarantined": s4,
            "sealed_gate_no_internet": s5,
            "router_preferred_then_trust_rank": s6,
            "missing_required_field_quarantined": s7,
            "deterministic": s8,
            "fetch_budget_respected": s9,
        },
        "boundary": "internet -> untrusted -> revalidate (P6+fuse) -> candidate; never direct LCF write",
        "neural_calls": 0,
        "lcf_written_directly": False,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_live_knowledge_smoke(), indent=2, sort_keys=True))
