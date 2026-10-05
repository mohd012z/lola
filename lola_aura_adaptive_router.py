"""Execution-time adaptive routing for AURA engine-backed providers."""
from __future__ import annotations

from typing import Mapping, Any

from lola_aura_adaptive_selector import EngineCandidate, SelectionMode, select_adaptive_engine
from lola_aura_routing import (
    RoutingContext,
    RoutingDecision,
    fingerprint_device_budget,
    fingerprint_engine_profile,
    fingerprint_qualification,
)


class AdaptiveProviderRouter:
    """Bind a queued AURA job to one evidence-eligible provider at execution time."""

    def select(
        self,
        job: Any,
        providers: Mapping[str, Any],
        context: RoutingContext,
    ) -> RoutingDecision:
        if context.device_budget is None:
            raise LookupError("adaptive routing requires a device budget")

        allowed_locations = set(job.capsule.allowed_locations)
        eligible_ids: set[str] = set()
        for provider_id, provider in providers.items():
            if not provider.available or not provider.supports(job.capability):
                continue
            if provider.location not in allowed_locations:
                continue
            if provider.location == "REMOTE" and not job.capsule.network_allowed:
                continue
            if provider.quality < job.capsule.quality_floor:
                continue
            eligible_ids.add(str(provider_id))

        candidates: list[EngineCandidate] = []
        for candidate in context.candidates:
            if candidate.engine_id not in eligible_ids:
                continue
            if candidate.engine_id not in providers:
                continue
            if context.mode == SelectionMode.PRODUCTION and context.require_production_admission:
                admission = context.production_admissions.get(candidate.engine_id)
                if (
                    admission is None
                    or not admission.accepted
                    or admission.engine_id != candidate.engine_id
                    or not admission.evidence_id.strip()
                ):
                    continue
            candidates.append(candidate)

        selected = select_adaptive_engine(
            candidates,
            job.capability,
            context.device_budget,
            quality_floor=job.capsule.quality_floor,
            mode=context.mode,
            current_engine_id=context.current_engine_id,
        )
        if selected.profile is None:
            raise LookupError("selected engine profile missing")
        provider = providers.get(selected.engine_id)
        if provider is None or str(provider.provider_id) != selected.engine_id:
            raise LookupError("selected engine/provider identity mismatch")

        admission = context.production_admissions.get(selected.engine_id)
        admission_id = admission.evidence_id if admission and admission.accepted else ""
        return RoutingDecision(
            provider_id=selected.engine_id,
            engine_id=selected.engine_id,
            mode=context.mode,
            capsule_fingerprint=job.capsule.fingerprint(),
            qualification_id=fingerprint_qualification(selected.qualification),
            admission_id=admission_id,
            profile_fingerprint=fingerprint_engine_profile(selected.profile),
            device_budget_fingerprint=fingerprint_device_budget(context.device_budget),
        )
