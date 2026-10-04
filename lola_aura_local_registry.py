"""Health-gated registration helpers for local AURA providers."""
from __future__ import annotations

from lola_aura_local_image import LocalImageProvider
from lola_aura_seed import AuraSeed, CapabilityProvider


def register_local_image_provider(
    aura: AuraSeed,
    provider: LocalImageProvider,
    *,
    quality: float = 0.9,
    cost: float = 1.0,
) -> bool:
    if not provider.health():
        return False
    aura.register(CapabilityProvider(
        provider_id=provider.provider_id,
        capabilities=provider.capabilities,
        location="LOCAL",
        quality=float(quality),
        cost=float(cost),
        available=True,
    ))
    return True
