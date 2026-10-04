"""MINIMA v1 pure minimum-intervention routing policy."""
from __future__ import annotations
from dataclasses import dataclass
from enum import IntEnum
from typing import Optional, Tuple


class MinimaLevel(IntEnum):
    M0=0; M1=1; M2=2; M3=3; M4=4; M5=5; M6=6; M7=7; M8=8


@dataclass(frozen=True)
class MinimaRequest:
    authority_valid: bool
    provenance_valid: bool
    already_satisfied: bool=False
    deterministic_direct: bool=False
    direct_route_id: str=""
    reusable_result_id: str=""
    reuse_provenance_bound: bool=False
    reuse_equivalence_verified: bool=False
    reuse_evidence_verified: bool=False
    reuse_environment_bound: bool=False
    reuse_validity_known: bool=False
    reuse_stale: bool=False
    reuse_contradicted: bool=False
    required_capability_id: str=""
    available_capabilities: Tuple[str, ...]=()
    deterministic_route_id: str=""
    deterministic_route_eligible: bool=False
    deterministic_evidence_sufficient: bool=False
    deterministic_native_only: bool=False

    def __post_init__(self) -> None:
        bool_fields=("authority_valid","provenance_valid","already_satisfied","deterministic_direct",
                     "reuse_provenance_bound","reuse_equivalence_verified","reuse_evidence_verified",
                     "reuse_environment_bound","reuse_validity_known","reuse_stale","reuse_contradicted",
                     "deterministic_route_eligible","deterministic_evidence_sufficient","deterministic_native_only")
        for name in bool_fields:
            if not isinstance(getattr(self,name),bool): raise TypeError(f"{name} must be bool")
        for name in ("direct_route_id","reusable_result_id","required_capability_id","deterministic_route_id"):
            if not isinstance(getattr(self,name),str): raise TypeError(f"{name} must be str")
        if not isinstance(self.available_capabilities,tuple) or not all(isinstance(x,str) for x in self.available_capabilities):
            raise TypeError("available_capabilities must be tuple[str, ...]")


@dataclass(frozen=True)
class MinimaDecision:
    level: Optional[MinimaLevel]
    route_id: str
    reason_code: str
    rejected_lower_levels: Tuple[str,...]=()


def _verified_reuse(r: MinimaRequest)->bool:
    return bool(r.reusable_result_id.strip() and r.reuse_provenance_bound and r.reuse_equivalence_verified
                and r.reuse_evidence_verified and r.reuse_environment_bound and r.reuse_validity_known
                and not r.reuse_stale and not r.reuse_contradicted)


def _exact_capability(r: MinimaRequest)->str:
    required=r.required_capability_id.strip()
    return required if required and required in r.available_capabilities else ""


def _deterministic_native(r: MinimaRequest)->str:
    route=r.deterministic_route_id.strip()
    if not route: return ""
    if not r.deterministic_route_eligible: return ""
    if not r.deterministic_evidence_sufficient: return ""
    if not r.deterministic_native_only: return ""
    return route


def select_minimum_route(r: MinimaRequest)->MinimaDecision:
    if not isinstance(r,MinimaRequest): raise TypeError("request must be MinimaRequest")
    if not r.authority_valid: return MinimaDecision(None,"","AUTHORITY_INVALID")
    if not r.provenance_valid: return MinimaDecision(None,"","PROVENANCE_INVALID")
    if r.already_satisfied: return MinimaDecision(MinimaLevel.M0,"already-satisfied","ALREADY_SATISFIED")
    if r.deterministic_direct:
        route=r.direct_route_id.strip()
        if not route: return MinimaDecision(None,"","INVALID_DIRECT_ROUTE")
        return MinimaDecision(MinimaLevel.M0,route,"DETERMINISTIC_DIRECT")
    rejected=["M0"]
    if _verified_reuse(r): return MinimaDecision(MinimaLevel.M1,r.reusable_result_id.strip(),"VERIFIED_REUSE",tuple(rejected))
    rejected.append("M1")
    capability=_exact_capability(r)
    if capability: return MinimaDecision(MinimaLevel.M2,capability,"EXACT_CAPABILITY_REUSE",tuple(rejected))
    rejected.append("M2")
    route=_deterministic_native(r)
    if route: return MinimaDecision(MinimaLevel.M3,route,"DETERMINISTIC_NATIVE",tuple(rejected))
    rejected.append("M3")
    return MinimaDecision(None,"","NO_ELIGIBLE_ROUTE",tuple(rejected))
