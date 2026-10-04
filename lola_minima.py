"""MINIMA v1 pure minimum-intervention routing policy, M0-M5."""
from __future__ import annotations
from dataclasses import dataclass
from enum import IntEnum
from typing import Optional, Tuple
class MinimaLevel(IntEnum): M0=0; M1=1; M2=2; M3=3; M4=4; M5=5; M6=6; M7=7; M8=8
@dataclass(frozen=True)
class MinimaRequest:
 authority_valid:bool; provenance_valid:bool; already_satisfied:bool=False; deterministic_direct:bool=False; direct_route_id:str=""
 reusable_result_id:str=""; reuse_provenance_bound:bool=False; reuse_equivalence_verified:bool=False; reuse_evidence_verified:bool=False; reuse_environment_bound:bool=False; reuse_validity_known:bool=False; reuse_stale:bool=False; reuse_contradicted:bool=False
 required_capability_id:str=""; available_capabilities:Tuple[str,...]=(); deterministic_route_id:str=""; deterministic_route_eligible:bool=False; deterministic_evidence_sufficient:bool=False; deterministic_native_only:bool=False
 kernel_fast_route_id:str=""; kernel_fast_eligible:bool=False; kernel_fast_gap_explicit:bool=False; kernel_fast_evidence_target_reachable:bool=False
 local_model_route_id:str=""; local_model_available:bool=False; local_model_eligible:bool=False; local_model_gap_explicit:bool=False; local_model_evidence_target_reachable:bool=False; local_model_failed:bool=False
@dataclass(frozen=True)
class MinimaDecision:
 level:Optional[MinimaLevel]; route_id:str; reason_code:str; rejected_lower_levels:Tuple[str,...]=()
def _reuse(r): return bool(r.reusable_result_id.strip() and r.reuse_provenance_bound and r.reuse_equivalence_verified and r.reuse_evidence_verified and r.reuse_environment_bound and r.reuse_validity_known and not r.reuse_stale and not r.reuse_contradicted)
def _cap(r):
 x=r.required_capability_id.strip(); return x if x and x in r.available_capabilities else ""
def _native(r):
 x=r.deterministic_route_id.strip(); return x if x and r.deterministic_route_eligible and r.deterministic_evidence_sufficient and r.deterministic_native_only else ""
def _fast(r):
 x=r.kernel_fast_route_id.strip(); return x if x and r.kernel_fast_eligible and r.kernel_fast_gap_explicit and r.kernel_fast_evidence_target_reachable else ""
def _local(r):
 x=r.local_model_route_id.strip(); return x if x and r.local_model_available and r.local_model_eligible and r.local_model_gap_explicit and r.local_model_evidence_target_reachable and not r.local_model_failed else ""
def select_minimum_route(r):
 if not isinstance(r,MinimaRequest): raise TypeError("request must be MinimaRequest")
 if not r.authority_valid:return MinimaDecision(None,"","AUTHORITY_INVALID")
 if not r.provenance_valid:return MinimaDecision(None,"","PROVENANCE_INVALID")
 if r.already_satisfied:return MinimaDecision(MinimaLevel.M0,"already-satisfied","ALREADY_SATISFIED")
 if r.deterministic_direct:
  x=r.direct_route_id.strip()
  if not x:return MinimaDecision(None,"","INVALID_DIRECT_ROUTE")
  return MinimaDecision(MinimaLevel.M0,x,"DETERMINISTIC_DIRECT")
 rej=["M0"]
 if _reuse(r):return MinimaDecision(MinimaLevel.M1,r.reusable_result_id.strip(),"VERIFIED_REUSE",tuple(rej))
 rej.append("M1"); x=_cap(r)
 if x:return MinimaDecision(MinimaLevel.M2,x,"EXACT_CAPABILITY_REUSE",tuple(rej))
 rej.append("M2"); x=_native(r)
 if x:return MinimaDecision(MinimaLevel.M3,x,"DETERMINISTIC_NATIVE",tuple(rej))
 rej.append("M3"); x=_fast(r)
 if x:return MinimaDecision(MinimaLevel.M4,x,"KERNEL_FAST_REASONING",tuple(rej))
 rej.append("M4"); x=_local(r)
 if x:return MinimaDecision(MinimaLevel.M5,x,"LOCAL_SMALL_MODEL",tuple(rej))
 rej.append("M5")
 if r.local_model_failed:return MinimaDecision(None,"","LOCAL_MODEL_FAILED_NO_NETWORK_FALLBACK",tuple(rej))
 return MinimaDecision(None,"","NO_ELIGIBLE_ROUTE",tuple(rej))
