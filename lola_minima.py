"""MINIMA v1 minimum-intervention policy, complete M0-M8 ladder."""
from __future__ import annotations
from dataclasses import dataclass
from enum import IntEnum
from typing import Optional,Tuple
class MinimaLevel(IntEnum):M0=0;M1=1;M2=2;M3=3;M4=4;M5=5;M6=6;M7=7;M8=8
@dataclass(frozen=True)
class MinimaRequest:
 authority_valid:bool;provenance_valid:bool;already_satisfied:bool=False;deterministic_direct:bool=False;direct_route_id:str="";reusable_result_id:str="";reuse_provenance_bound:bool=False;reuse_equivalence_verified:bool=False;reuse_evidence_verified:bool=False;reuse_environment_bound:bool=False;reuse_validity_known:bool=False;reuse_stale:bool=False;reuse_contradicted:bool=False;required_capability_id:str="";available_capabilities:Tuple[str,...]=();deterministic_route_id:str="";deterministic_route_eligible:bool=False;deterministic_evidence_sufficient:bool=False;deterministic_native_only:bool=False;kernel_fast_route_id:str="";kernel_fast_eligible:bool=False;kernel_fast_gap_explicit:bool=False;kernel_fast_evidence_target_reachable:bool=False;local_model_route_id:str="";local_model_available:bool=False;local_model_eligible:bool=False;local_model_gap_explicit:bool=False;local_model_evidence_target_reachable:bool=False;local_model_failed:bool=False;specialist_route_id:str="";specialist_eligible:bool=False;specialist_gap_explicit:bool=False;specialist_required_modality:bool=False;specialist_evidence_target_reachable:bool=False;specialist_bounded:bool=False;agent_route_id:str="";agent_eligible:bool=False;agent_gap_explicit:bool=False;agent_independent_work:bool=False;agent_dependency_graph_acyclic:bool=False;agent_count:int=0;agent_count_minimal:bool=False;agent_verifier_required:bool=False;agent_verifier_present:bool=False;external_route_id:str="";external_authorized:bool=False;external_eligible:bool=False;external_gap_explicit:bool=False;external_staged_research_ready:bool=False;external_privacy_allowed:bool=False;external_evidence_target_reachable:bool=False;novelty_freeze_required:bool=False;novelty_frozen:bool=False
@dataclass(frozen=True)
class MinimaDecision:level:Optional[MinimaLevel];route_id:str;reason_code:str;rejected_lower_levels:Tuple[str,...]=()
def _reuse(r):return r.reusable_result_id.strip() if r.reusable_result_id.strip() and r.reuse_provenance_bound and r.reuse_equivalence_verified and r.reuse_evidence_verified and r.reuse_environment_bound and r.reuse_validity_known and not r.reuse_stale and not r.reuse_contradicted else ""
def _cap(r):x=r.required_capability_id.strip();return x if x and x in r.available_capabilities else ""
def _native(r):x=r.deterministic_route_id.strip();return x if x and r.deterministic_route_eligible and r.deterministic_evidence_sufficient and r.deterministic_native_only else ""
def _fast(r):x=r.kernel_fast_route_id.strip();return x if x and r.kernel_fast_eligible and r.kernel_fast_gap_explicit and r.kernel_fast_evidence_target_reachable else ""
def _local(r):x=r.local_model_route_id.strip();return x if x and r.local_model_available and r.local_model_eligible and r.local_model_gap_explicit and r.local_model_evidence_target_reachable and not r.local_model_failed else ""
def _special(r):x=r.specialist_route_id.strip();return x if x and r.specialist_eligible and r.specialist_gap_explicit and r.specialist_required_modality and r.specialist_evidence_target_reachable and r.specialist_bounded else ""
def _agents(r):
 x=r.agent_route_id.strip();v=(not r.agent_verifier_required or r.agent_verifier_present)
 return x if x and r.agent_eligible and r.agent_gap_explicit and r.agent_independent_work and r.agent_dependency_graph_acyclic and r.agent_count>1 and r.agent_count_minimal and v else ""
def _external(r):
 x=r.external_route_id.strip();novel=(not r.novelty_freeze_required or r.novelty_frozen)
 return x if x and r.external_authorized and r.external_eligible and r.external_gap_explicit and r.external_staged_research_ready and r.external_privacy_allowed and r.external_evidence_target_reachable and novel else ""
def select_minimum_route(r):
 if not isinstance(r,MinimaRequest):raise TypeError("request must be MinimaRequest")
 if not r.authority_valid:return MinimaDecision(None,"","AUTHORITY_INVALID")
 if not r.provenance_valid:return MinimaDecision(None,"","PROVENANCE_INVALID")
 if r.already_satisfied:return MinimaDecision(MinimaLevel.M0,"already-satisfied","ALREADY_SATISFIED")
 if r.deterministic_direct:
  x=r.direct_route_id.strip()
  if not x:return MinimaDecision(None,"","INVALID_DIRECT_ROUTE")
  return MinimaDecision(MinimaLevel.M0,x,"DETERMINISTIC_DIRECT")
 rej=["M0"]
 routes=((MinimaLevel.M1,_reuse,"VERIFIED_REUSE"),(MinimaLevel.M2,_cap,"EXACT_CAPABILITY_REUSE"),(MinimaLevel.M3,_native,"DETERMINISTIC_NATIVE"),(MinimaLevel.M4,_fast,"KERNEL_FAST_REASONING"),(MinimaLevel.M5,_local,"LOCAL_SMALL_MODEL"),(MinimaLevel.M6,_special,"BOUNDED_SPECIALIST"),(MinimaLevel.M7,_agents,"BOUNDED_PARALLEL_AGENTS"),(MinimaLevel.M8,_external,"AUTHORIZED_EXTERNAL"))
 for level,fn,reason in routes:
  x=fn(r)
  if x:return MinimaDecision(level,x,reason,tuple(rej))
  rej.append(level.name)
  if level==MinimaLevel.M5 and r.local_model_failed:return MinimaDecision(None,"","LOCAL_MODEL_FAILED_NO_NETWORK_FALLBACK",tuple(rej))
 return MinimaDecision(None,"","NO_ELIGIBLE_ROUTE",tuple(rej))
