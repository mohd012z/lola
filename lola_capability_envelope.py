"""Capability envelope — one kernel, three runtimes.

Anam's 2026-10-04 directive: *"one LOLA cognitive runtime whose capability
envelope changes depending on where it runs: Android = portable, Web =
universal, Desktop/server = heavy. Same Kernel, same protocol, same evidence
semantics, same memory model."*

This module is that directive made concrete, built the same way as the rest of
the stack: **deterministic, stdlib-only, zero model calls**. It does not
re-implement cognition. It composes the existing kernel:

- the cognition ladder (``lola_cognition_ladder.smallest_capability``) is the
  single shared decision path;
- the model-tier dispatch contract (``lola_model_tiers.TierRegistry`` /
  ``ModelTier``) is the single shared run layer;
- the knowledge store (``lola_lks``) supplies the one shared memory model and
  the E0-E6 evidence classes.

An **envelope** is therefore nothing more than *what this runtime registers*:
which model tiers are present, whether network is available, and the budget.
The envelope changes *capability*, never the protocol, the evidence semantics,
or the memory model — those are carried as identical constants on every
envelope so the "same kernel" claim is checkable, not asserted.

The three canonical envelopes:

- **PORTABLE** (Android): the offline floor. L0-L4 deterministic cognition is
  always available; L5/L6 local models appear *only* when a GGUF has been
  imported into the runtime's ``ModelStore``; L7 external appears only with
  network. This is where the GGUF import capability (``lola_gguf.ModelStore``)
  plugs in directly.
- **UNIVERSAL** (Web): the full protocol surface over network. L0-L4 plus L7
  external (web has network); local GGUF execution is optional and only
  present if the web host exposes models.
- **HEAVY** (Desktop/server): everything — all local tiers, network, and the
  largest budget.

Nothing here runs a model. A "registered" tier is a declared capability
exactly as in ``lola_model_tiers``.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Mapping, Sequence

from lola_model_tiers import ModelTier, TierRegistry

# -- the invariants that must NOT change across runtimes ---------------------
# Every envelope carries these verbatim. If a future change makes them
# differ, the "same kernel" guarantee is broken and the smoke fails.

PROTOCOL_VERSION = "lola-kernel/v1"
MEMORY_MODEL = "lks/v1"
# The E0-E6 evidence classes, mirroring lola_lks (the one shared memory model).
EVIDENCE_CLASSES = ("E0", "E1", "E2", "E3", "E4", "E5", "E6")

# Ladder level names that are model rungs (served by registered tiers).
_MODEL_LEVELS = ("L5", "L6", "L7")
# Deterministic / human levels that are always part of the kernel surface.
_BASE_LEVELS = ("L0", "L1", "L2", "L3", "L4", "L8")

RUNTIME_ANDROID = "android"
RUNTIME_WEB = "web"
RUNTIME_DESKTOP = "desktop"

# Model cost-rank policy: how an imported GGUF maps to a ladder tier. A model
# under this many parameters is the "tiny" local rung (L5); at or above it the
# "large" local rung (L6). Deterministic, documented, single source of truth.
_TINY_PARAM_CUTOFF = 2_000_000_000
_TINY_COST_RANK = 1
_LARGE_COST_RANK = 2
_REMOTE_COST_RANK = 3


class EnvelopeError(ValueError):
    """An inconsistent capability envelope was requested."""


@dataclass(frozen=True)
class RuntimeProfile:
    """What a runtime has: its identity, resources, and budget.

    Defaults deny (no network, no models, no human) so a bare profile is the
    most-restricted envelope; callers opt into capability explicitly.
    """
    runtime: str
    has_network: bool = False
    human_available: bool = False
    budget_tokens: int = 0
    # imported GGUF models: model_id -> total parameter count (or None if the
    # header did not carry dims). Populated from lola_gguf.ModelStore.
    local_models: Mapping[str, int | None] = field(default_factory=dict)

    def __post_init__(self) -> None:
        if self.runtime not in (RUNTIME_ANDROID, RUNTIME_WEB, RUNTIME_DESKTOP):
            raise EnvelopeError(
                f"unknown runtime {self.runtime!r} "
                f"(expected one of android/web/desktop)")
        if self.budget_tokens < 0:
            raise EnvelopeError("budget_tokens must be >= 0")


@dataclass(frozen=True)
class CapabilityEnvelope:
    """The set of capabilities available on one runtime.

    ``reachable_levels`` is the full ladder surface (L0-L8) that can close a
    gap on this runtime; ``model_tiers`` is the ``TierRegistry`` this runtime
    actually declares (the only tiers visible to the ladder). The protocol /
    memory / evidence constants are identical on every envelope.
    """
    profile: RuntimeProfile
    model_tiers: tuple[ModelTier, ...]
    reachable_levels: tuple[str, ...]
    excluded: tuple[str, ...]
    reasons: tuple[str, ...]
    protocol: str = PROTOCOL_VERSION
    memory_model: str = MEMORY_MODEL
    evidence_classes: tuple[str, ...] = EVIDENCE_CLASSES

    # -- the shared kernel surface -----------------------------------------

    @property
    def tier_names(self) -> tuple[str, ...]:
        """Tier names to pass as ``smallest_capability(tiers=...)``."""
        return tuple(t.name for t in self.model_tiers)

    def registry(self) -> TierRegistry:
        return TierRegistry(self.model_tiers)

    def has_level(self, level: str) -> bool:
        return level in self.reachable_levels

    def to_dict(self) -> dict:
        return {
            "runtime": self.profile.runtime,
            "reachable_levels": list(self.reachable_levels),
            "tier_names": self.tier_names,
            "excluded": list(self.excluded),
            "reasons": list(self.reasons),
            "protocol": self.protocol,
            "memory_model": self.memory_model,
            "evidence_classes": list(self.evidence_classes),
            "has_network": self.profile.has_network,
            "human_available": self.profile.human_available,
            "budget_tokens": self.profile.budget_tokens,
            "local_model_count": len(self.profile.local_models),
        }


def _build_tiers(profile: RuntimeProfile):
    """Derive the declared model tiers from a runtime's resources.

    Returns (tiers, excluded, reasons). A local tier is declared *only* if a
    matching GGUF is present in the store; the remote tier only if network is
    available. This is exactly the "tiny default is a property of
    registration" rule from ``lola_model_tiers`` applied per-runtime.
    """
    tiers: list[ModelTier] = []
    excluded: list[str] = []
    reasons: list[str] = []

    small = [m for m, p in profile.local_models.items()
             if p is None or p < _TINY_PARAM_CUTOFF]
    large = [m for m, p in profile.local_models.items()
             if p is not None and p >= _TINY_PARAM_CUTOFF]

    if small or large:
        if small:
            tiers.append(ModelTier("tiny_local", "L5", _TINY_COST_RANK,
                                   adapter_name=f"gguf:{sorted(small)[0]}"))
            reasons.append(f"L5 available: {len(small)} small GGUF imported")
        else:
            excluded.append("L5")
            reasons.append("L5 excluded: no small (<2B) GGUF imported")
        if large:
            tiers.append(ModelTier("large_local", "L6", _LARGE_COST_RANK,
                                   adapter_name=f"gguf:{sorted(large)[0]}"))
            reasons.append(f"L6 available: {len(large)} large (>=2B) GGUF imported")
        else:
            excluded.append("L6")
            reasons.append("L6 excluded: no large (>=2B) GGUF imported")
    else:
        excluded += ["L5", "L6"]
        reasons.append("L5/L6 excluded: no GGUF imported into this runtime's store")

    if profile.has_network:
        tiers.append(ModelTier("remote_optional", "L7", _REMOTE_COST_RANK,
                               adapter_name="remote"))
        reasons.append("L7 available: network present")
    else:
        excluded.append("L7")
        reasons.append("L7 excluded: no network")

    if not profile.human_available:
        excluded.append("L8")
        reasons.append("L8 excluded: human escalation disabled")

    return tuple(tiers), tuple(sorted(set(excluded))), tuple(reasons)


def build_envelope(profile: RuntimeProfile) -> CapabilityEnvelope:
    """Construct the capability envelope for a runtime profile.

    ``reachable_levels`` is the base kernel surface (L0-L4, plus L8 if a human
    is available) plus any model levels that have a declared tier. The order
    is the ladder order L0..L8, so a reader can see the envelope as a
    contiguous prefix with the unavailable rungs dropped.
    """
    tiers, excluded, reasons = _build_tiers(profile)
    reachable = [lvl for lvl in _BASE_LEVELS
                 if not (lvl == "L8" and not profile.human_available)]
    for lvl in _MODEL_LEVELS:
        if any(t.ladder_level == lvl for t in tiers):
            reachable.append(lvl)
    # present in canonical L0..L8 order
    order = ["L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8"]
    reachable = tuple(l for l in order if l in reachable)
    return CapabilityEnvelope(
        profile=profile, model_tiers=tiers, reachable_levels=reachable,
        excluded=excluded, reasons=reasons)


# -- the three canonical envelopes ------------------------------------------

def portable_envelope(*, models: Mapping[str, int | None] | None = None,
                      has_network: bool = False,
                      human_available: bool = True,
                      budget_tokens: int = 4096) -> CapabilityEnvelope:
    """Android = portable LOLA: offline floor + imported GGUF models."""
    return build_envelope(RuntimeProfile(
        runtime=RUNTIME_ANDROID, has_network=has_network,
        human_available=human_available, budget_tokens=budget_tokens,
        local_models=dict(models or {})))


def universal_envelope(*, models: Mapping[str, int | None] | None = None,
                       has_network: bool = True,
                       human_available: bool = True,
                       budget_tokens: int = 8192) -> CapabilityEnvelope:
    """Web = universal LOLA: full protocol surface over network."""
    return build_envelope(RuntimeProfile(
        runtime=RUNTIME_WEB, has_network=has_network,
        human_available=human_available, budget_tokens=budget_tokens,
        local_models=dict(models or {})))


def heavy_envelope(*, models: Mapping[str, int | None] | None = None,
                   has_network: bool = True,
                   human_available: bool = True,
                   budget_tokens: int = 65536) -> CapabilityEnvelope:
    """Desktop/server = heavy LOLA: everything the kernel can do."""
    return build_envelope(RuntimeProfile(
        runtime=RUNTIME_DESKTOP, has_network=has_network,
        human_available=human_available, budget_tokens=budget_tokens,
        local_models=dict(models or {})))


# -- smoke -------------------------------------------------------------------

def run_envelope_smoke() -> dict:
    """Deterministic, zero-model smoke.

    Proves the three guarantees of the directive:
      1. **same kernel / protocol / evidence / memory** — all three envelopes
         carry identical PROTOCOL_VERSION, MEMORY_MODEL and EVIDENCE_CLASSES;
      2. **envelope changes with runtime** — android (offline, no model)
         cannot reach L5/L6/L7; the same kernel with a GGUF imported reaches
         L5; heavy reaches all;
      3. **it composes with the real ladder** — feeding each envelope's tier
         names into ``smallest_capability`` yields a different reachable
         model rung per runtime, with the single shared decision path.
    """
    import lola_cognition_ladder as ladder

    checks: list[str] = []
    failures: list[str] = []

    def check(name: str, cond: bool, detail: str = "") -> None:
        (checks if cond else failures).append(name if cond else f"{name}: {detail}")

    android_off = portable_envelope()                                  # no model, no net
    android_gguf = portable_envelope(models={"tinyllama": 1_100_000_000})
    android_big = portable_envelope(models={"heavy7b": 7_000_000_000})
    web = universal_envelope()
    heavy = heavy_envelope(models={"tinyllama": 1_100_000_000,
                                   "heavy7b": 7_000_000_000})

    # 1) same kernel / protocol / evidence / memory across all three.
    for env in (android_off, android_gguf, android_big, web, heavy):
        check(f"protocol {env.profile.runtime}", env.protocol == PROTOCOL_VERSION,
              f"got {env.protocol}")
        check(f"memory {env.profile.runtime}", env.memory_model == MEMORY_MODEL,
              f"got {env.memory_model}")
        check(f"evidence {env.profile.runtime}",
              tuple(env.evidence_classes) == EVIDENCE_CLASSES,
              f"got {env.evidence_classes}")

    # 2) envelope changes with runtime.
    check("android-offline excludes L5/L6/L7",
          set(android_off.excluded) >= {"L5", "L6", "L7"},
          f"got {android_off.excluded}")
    check("android-offline reachable = base only",
          android_off.reachable_levels == ("L0", "L1", "L2", "L3", "L4", "L8"),
          f"got {android_off.reachable_levels}")
    check("android+small-gguf reaches L5",
          android_gguf.has_level("L5") and "L5" not in android_gguf.excluded,
          f"reachable {android_gguf.reachable_levels}")
    check("android+small-gguf still excludes L6",
          "L6" in android_gguf.excluded, f"got {android_gguf.excluded}")
    check("android+large-gguf reaches L6 not L5",
          android_big.has_level("L6") and "L5" in android_big.excluded,
          f"reachable {android_big.reachable_levels}")
    check("web reaches L7 (network)", web.has_level("L7"),
          f"got {web.reachable_levels}")
    check("heavy reaches all L0-L8",
          heavy.reachable_levels == ("L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8"),
          f"got {heavy.reachable_levels}")

    # 3) composes with the real shared ladder (single decision path).
    # A pure model gap (no knowledge/experience/derivation/novelty) climbs to
    # the cheapest *registered* model rung. The SAME function, different
    # envelopes, different rungs.
    def rung(env: CapabilityEnvelope) -> str:
        d = ladder.smallest_capability(
            gap_type="MODEL", tiers=set(env.tier_names),
            network_available=env.profile.has_network,
            human_required=False)
        return d.level

    check("ladder: android-offline model gap -> no model rung",
          rung(android_off) not in _MODEL_LEVELS, f"got {rung(android_off)}")
    check("ladder: android+small-gguf -> L5", rung(android_gguf) == "L5",
          f"got {rung(android_gguf)}")
    check("ladder: android+large-gguf -> L6", rung(android_big) == "L6",
          f"got {rung(android_big)}")
    check("ladder: web (no local model) -> L7", rung(web) == "L7",
          f"got {rung(web)}")
    check("ladder: heavy -> L5 (cheapest registered first)", rung(heavy) == "L5",
          f"got {rung(heavy)}")

    # 4) registry invariants hold: distinct cost ranks, valid levels.
    for env in (android_gguf, heavy):
        reg = env.registry()
        check(f"registry ok {env.profile.runtime}",
              len(reg.names()) == len(env.model_tiers))

    # 5) zero model calls: envelope module never imports a model runtime.
    check("zero model calls", _no_model_runtime())

    return {
        "passed": not failures,
        "checks": checks,
        "failures": failures,
        "check_count": len(checks),
    }


import sys as _sys

_NO_MODEL_RUNTIME = ("torch", "llama_cpp", "ggml", "ctransformers", "transformers")


def _no_model_runtime() -> bool:
    return not any(m in _sys.modules for m in _NO_MODEL_RUNTIME)


if __name__ == "__main__":
    import json
    print(json.dumps(run_envelope_smoke(), indent=2, sort_keys=True))
