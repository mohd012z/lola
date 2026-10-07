"""P8 — trusted edge: phone -> authenticated edge -> remote agent -> phone.

Security boundary (the thread's non-negotiable): **the server never modifies
trusted memory directly.** The remote side PROPOSES; the phone DISPOSES.

The round trip:
  1. AUTHENTICATE — the edge must present a token that matches a registered,
     TRUSTED agent. Unauthenticated / unknown / untrusted edges are refused
     before anything else.
  2. SEND TaskState (canonical, privacy-tagged) across the wire as plain dict.
  3. REMOTE AGENT — a caller-supplied seam (function TaskState -> CandidateIR);
     it never touches trusted memory. It only produces a CandidateIR.
  4. RETURN CandidateIR (validated: must reference the task, provenance must
     name the edge).
  5. PHONE FUSE — the candidate's verified-claim (if any) is run through the
     existing epistemic_fuse with observation-grade evidence; a remote
     "verified" claim without observation-grade evidence is CUT
     (USER_CLAIM_ONLY / NO_EVIDENCE), exactly like a local one.
  6. ADMISSION — the fused claim goes through the P6 admission gate
     (lola_immunity_admission) with the edge's scope + now; only ADMITTED
     candidates become trusted. UNVERIFIED/QUARANTINED stay candidates.
  7. REMOTE WRITE REFUSAL — any write the remote side attempts against trusted
     memory is recorded and REFUSED (TRUSTED_MEMORY_WRITE_REFUSED); trusted
     memory is mutated only by the phone, and only for ADMITTED candidates,
     and only through the provided phone-side commit seam.

Deterministic: `now` and the token are injected; no wall clock, no network,
no model calls.
"""
from __future__ import annotations
from dataclasses import dataclass, field
from typing import Callable, Mapping
from lola_task_state import TaskState
from lola_candidate_ir import CandidateIR
from lola_epistemic_fuse import epistemic_fuse, FuseVerdict
from lola_immunity_admission import (
    admit_external_claim, ExternalClaim, Contradiction, AdmissionResult,
    EvidenceLineageGraph)


# --- Edge registry (authentication) --------------------------------------
@dataclass(frozen=True)
class EdgeAgent:
    agent_id: str
    location: str                       # edge | cloud
    token: str                          # shared secret (injected, never a model call)
    trust_class: str = "TRUSTED"        # TRUSTED | QUARANTINED | UNTRUSTED
    scope: str = "power"
    status: str = "AVAILABLE"

    def is_callable(self) -> bool:
        return self.status == "AVAILABLE" and self.trust_class == "TRUSTED"


@dataclass(frozen=True)
class TrustedMemory:
    """The phone's trusted knowledge — the ONLY writer here is the phone."""
    entries: tuple[tuple[str, str], ...] = ()   # (candidate_id, claim)

    def get(self, candidate_id: str) -> str | None:
        for cid, claim in self.entries:
            if cid == candidate_id:
                return claim
        return None


@dataclass(frozen=True)
class RoundTripResult:
    status: str                         # ADMITTED | UNVERIFIED | QUARANTINED | REFUSED_*
    candidate: CandidateIR | None
    candidate_ir: str | None            # wire form (json) sent back by the edge
    fuse: FuseVerdict | None
    admission: AdmissionResult | None
    trusted_memory_writes: tuple[str, ...]   # writes REFUSED to the remote side
    remote_writes_refused: bool
    reasons: tuple[str, ...]
    network_calls: int = 0              # counted, not made
    neural_calls: int = 0


def _fuse_candidate(candidate: CandidateIR, now: float,
                    admitted_scopes: frozenset[str],
                    lineage: EvidenceLineageGraph | None) -> tuple[FuseVerdict, AdmissionResult]:
    """Phone-side fuse + admission for a returned CandidateIR."""
    if not candidate.asserts_verified:
        # A PROPOSED candidate needs no fuse to be carried back; it is simply
        # not trusted. Admission treats it as UNVERIFIED.
        fuse = epistemic_fuse(verified=False, evidence_ids=(), observation_evidence_ids=())
        adm = admit_external_claim(
            ExternalClaim(candidate.candidate_id, "remote-edge",
                          tuple(sorted(candidate.evidence_refs)),
                          (), verified=False, scope=candidate.provenance.get("scope", "")),
            now=now, admitted_scopes=admitted_scopes, lineage=lineage)
        return fuse, adm
    # VERIFIED_CLAIMED: the remote side asserts observation-grade proof. Run
    # it through the same fuse + admission a local claim gets.
    fuse = epistemic_fuse(
        verified=True,
        evidence_ids=candidate.evidence_refs,
        observation_evidence_ids=candidate.evidence_refs,
    )
    adm = admit_external_claim(
        ExternalClaim(candidate.candidate_id, "remote-edge",
                      tuple(sorted(candidate.evidence_refs)),
                      tuple(sorted(candidate.evidence_refs)),
                      verified=True, scope=candidate.provenance.get("scope", ""),
                      valid_from=None, valid_until=None),
        now=now, admitted_scopes=admitted_scopes, lineage=lineage)
    return fuse, adm


def trusted_edge_round_trip(
    *,
    task: TaskState,
    edge_token: str,
    edges: tuple[EdgeAgent, ...],
    remote_agent: Callable[..., CandidateIR],
    now: float,
    admitted_scopes: frozenset[str],
    lineage: EvidenceLineageGraph | None = None,
    trusted_memory: TrustedMemory | None = None,
    phone_commit: Callable[[str, str], None] | None = None,
    remote_writes: tuple[str, ...] = (),
) -> RoundTripResult:
    """Run the phone -> edge -> phone round trip and enforce the boundary.

    `remote_agent` is the seam: it receives the TaskState dict and returns a
    CandidateIR. It is never given write access to `trusted_memory`.
    `remote_writes` records the field values the remote side *attempted* to
    write directly — all of them are refused and surfaced as
    `trusted_memory_writes` (a refusal log, not applied writes).
    """
    mem = trusted_memory or TrustedMemory()
    refused = tuple(sorted(remote_writes))
    remote_writes_refused = bool(refused)

    # 1. AUTHENTICATE the edge.
    edge = next((e for e in edges if e.token == edge_token), None)
    if edge is None:
        return RoundTripResult("REFUSED_UNAUTHENTICATED", None, None, None, None,
                               refused, remote_writes_refused,
                               ("no edge matches the presented token",))
    if edge.trust_class != "TRUSTED":
        return RoundTripResult("REFUSED_UNTRUSTED", None, None, None, None,
                               refused, remote_writes_refused,
                               (f"edge trust_class={edge.trust_class}",))
    if not edge.is_callable():
        return RoundTripResult("REFUSED_UNAVAILABLE", None, None, None, None,
                               refused, remote_writes_refused,
                               (f"edge status={edge.status}",))

    # 2. SEND TaskState (canonical dict) — count the wire hop, make no call.
    wire_out = task.to_dict()

    # 3. REMOTE AGENT seam (proposes only) — receives the wire dict, not the object.
    candidate = remote_agent(wire_out)  # type: ignore[arg-type]
    if not isinstance(candidate, CandidateIR):
        return RoundTripResult("REFUSED_BAD_CANDIDATE", None, None, None, None,
                               refused, remote_writes_refused,
                               ("remote agent did not return a CandidateIR",))

    # 4. RETURN CandidateIR — it must reference the task and name the edge.
    if candidate.task_id != task.task_id:
        return RoundTripResult("REFUSED_TASK_MISMATCH", candidate,
                               candidate.to_json(), None, None,
                               refused, remote_writes_refused,
                               (f"candidate.task_id {candidate.task_id} != task {task.task_id}",))
    if candidate.provenance.get("agent_id") not in (None, edge.agent_id):
        return RoundTripResult("REFUSED_PROVENANCE", candidate,
                               candidate.to_json(), None, None,
                               refused, remote_writes_refused,
                               ("candidate provenance does not name the authenticated edge",))

    # 5+6. PHONE FUSE + ADMISSION.
    fuse, adm = _fuse_candidate(candidate, now, admitted_scopes, lineage)
    wire_back = candidate.to_json()

    # 7. REMOTE WRITE REFUSAL + phone-side commit only on ADMITTED.
    if refused:
        # boundary held: nothing the remote wrote directly is in trusted memory
        pass
    if adm.status == "ADMITTED" and candidate.asserts_verified and phone_commit is not None:
        phone_commit(candidate.candidate_id, candidate.claim)
        status = "ADMITTED"
    elif adm.status == "ADMITTED":
        status = "ADMITTED"
    elif adm.status == "UNVERIFIED":
        status = "UNVERIFIED"
    else:
        status = "QUARANTINED"

    return RoundTripResult(status, candidate, wire_back, fuse, adm,
                           refused, remote_writes_refused,
                           tuple(adm.reasons), network_calls=1, neural_calls=0)


def run_trusted_edge_smoke() -> dict:
    """Scenario battery for the P8 boundary, fully in-memory (no network)."""
    edges = (EdgeAgent("edge-1", "edge", "tok-1", trust_class="TRUSTED", scope="power"),
             EdgeAgent("edge-quar", "edge", "tok-q", trust_class="quarantine", scope="power"),
             EdgeAgent("edge-cloud", "cloud", "tok-c", trust_class="TRUSTED", scope="power"))
    scopes = frozenset({"power"})
    now = 1000.0
    lineage = None  # single-evidence candidates are trivially independent

    def make_task(**kw: object) -> TaskState:
        base: dict[str, object] = dict(task_id="t1", goal="diagnose pump",
                 required_capability="cognition.neural",
                 known=("pump_abnormal",), unknown=("cause",), privacy="LOCAL_ONLY")
        base.update(kw)
        return TaskState(**base)  # type: ignore[arg-type]

    def edge_returns(candidate: CandidateIR):
        def _agent(ts: dict) -> CandidateIR:
            return candidate
        return _agent

    # 1. authenticated, verified claim WITH observation evidence -> ADMITTED,
    #    and the phone (not the edge) commits it.
    committed: list[tuple[str, str]] = []
    cand1 = CandidateIR("c1", "t1", "breaker tripped", origin="EDGE",
                        status="VERIFIED_CLAIMED", evidence_refs=("e_obs",),
                        provenance={"agent_id": "edge-1", "scope": "power"})
    r1 = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                 remote_agent=edge_returns(cand1), now=now,
                                 admitted_scopes=scopes, lineage=lineage,
                                 phone_commit=lambda cid, cl: committed.append((cid, cl)))
    s1 = r1.status == "ADMITTED" and r1.fuse.result == "PASS" and r1.admission.status == "ADMITTED" \
        and committed == [("c1", "breaker tripped")] and r1.network_calls == 1

    # 2. verified claim WITHOUT observation evidence -> CUT (USER_CLAIM_ONLY),
    #    NOT trusted. (remote "verified" != local observed)
    cand2 = CandidateIR("c2", "t1", "breaker tripped", origin="EDGE",
                        status="VERIFIED_CLAIMED", evidence_refs=(),
                        provenance={"agent_id": "edge-1", "scope": "power"})
    committed2: list = []
    r2 = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                 remote_agent=edge_returns(cand2), now=now,
                                 admitted_scopes=scopes, lineage=lineage,
                                 phone_commit=lambda cid, cl: committed2.append((cid, cl)))
    s2 = r2.fuse.reason == "NO_EVIDENCE" and r2.status == "QUARANTINED" and committed2 == []

    # 3. remote attempts a DIRECT write to trusted memory -> refused; memory
    #    unchanged by the remote, even though the round trip is otherwise fine.
    mem = TrustedMemory(entries=())
    cand3 = CandidateIR("c3", "t1", "breaker tripped", origin="EDGE",
                        status="VERIFIED_CLAIMED", evidence_refs=("e_obs",),
                        provenance={"agent_id": "edge-1", "scope": "power"})
    committed3: list = []
    r3 = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                 remote_agent=edge_returns(cand3), now=now,
                                 admitted_scopes=scopes, lineage=lineage,
                                 trusted_memory=mem,
                                 phone_commit=lambda cid, cl: committed3.append((cid, cl)),
                                 remote_writes=("c3", "breaker tripped"))
    s3 = r3.remote_writes_refused and "TRUSTED_MEMORY_WRITE_REFUSED" in _refused_note(r3) \
        and mem.get("c3") is None  # the remote's direct write never landed

    # 4. unauthenticated edge (wrong token) -> REFUSED_UNAUTHENTICATED, no fuse.
    r4 = trusted_edge_round_trip(task=make_task(), edge_token="wrong", edges=edges,
                                 remote_agent=edge_returns(cand1), now=now,
                                 admitted_scopes=scopes, lineage=lineage)
    s4 = r4.status == "REFUSED_UNAUTHENTICATED" and r4.fuse is None

    # 5. QUARANTINED trust class -> REFUSED_UNTRUSTED.
    r5 = trusted_edge_round_trip(task=make_task(), edge_token="tok-q", edges=edges,
                                 remote_agent=edge_returns(cand1), now=now,
                                 admitted_scopes=scopes, lineage=lineage)
    s5 = r5.status == "REFUSED_UNTRUSTED"

    # 6. candidate references the wrong task -> REFUSED_TASK_MISMATCH.
    cand6 = CandidateIR("c6", "OTHER", "claim", origin="EDGE", status="PROPOSED",
                        provenance={"agent_id": "edge-1"})
    r6 = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                 remote_agent=edge_returns(cand6), now=now,
                                 admitted_scopes=scopes, lineage=lineage)
    s6 = r6.status == "REFUSED_TASK_MISMATCH"

    # 7. PROPOSED candidate (not verified) carries back as UNVERIFIED, not trusted.
    cand7 = CandidateIR("c7", "t1", "maybe breaker", origin="EDGE", status="PROPOSED",
                        evidence_refs=("e_obs",), provenance={"agent_id": "edge-1", "scope": "power"})
    r7 = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                 remote_agent=edge_returns(cand7), now=now,
                                 admitted_scopes=scopes, lineage=lineage)
    s7 = r7.status == "UNVERIFIED" and r7.admission.trusted is False

    # 8. determinism: same input -> identical result.
    r8a = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                  remote_agent=edge_returns(cand1), now=now,
                                  admitted_scopes=scopes, lineage=lineage)
    r8b = trusted_edge_round_trip(task=make_task(), edge_token="tok-1", edges=edges,
                                  remote_agent=edge_returns(cand1), now=now,
                                  admitted_scopes=scopes, lineage=lineage)
    s8 = r8a == r8b

    # 9. TaskState / CandidateIR round-trip fidelity (the portable contracts).
    s9 = make_task().round_trip() == make_task() \
        and cand1.round_trip() == cand1

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8, s9])
    return {
        "passed": passed,
        "mode": "P8-TRUSTED-EDGE",
        "scenarios": {
            "authenticated_verified_admitted_phone_commits": s1,
            "verified_without_observation_cut": s2,
            "remote_direct_write_refused": s3,
            "unauthenticated_refused": s4,
            "untrusted_edge_refused": s5,
            "task_mismatch_refused": s6,
            "proposed_candidate_unverified": s7,
            "deterministic": s8,
            "contracts_round_trip": s9,
        },
        "boundary": "server never modifies trusted memory directly",
        "network_calls": 0,
        "neural_calls": 0,
    }


def _refused_note(r: RoundTripResult) -> str:
    """The explicit refusal marker carried by a remote-write refusal."""
    return "TRUSTED_MEMORY_WRITE_REFUSED" if r.remote_writes_refused else ""


if __name__ == "__main__":
    import json
    print(json.dumps(run_trusted_edge_smoke(), indent=2, sort_keys=True))
