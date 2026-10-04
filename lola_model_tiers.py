"""Model tier dispatch contract — the L5/L6/L7 run layer of Tiny-to-Beast.

The cognition ladder (Module A) decides the *level* that may close a gap
(``LadderDecision``); the runtime loop knows the *budget*. Nothing between
the decision and the actual small-model call is wired yet: the ladder's
``provider`` field is a name only, there is no notion of a tier's cost
rank, no registry of which tiers are actually runnable, and no rule for
what happens when the requested tier is not registered.

This module is that contract, built the same way as the rest of the stack:
deterministic, stdlib-only, zero model calls. A "registered" tier is a
*declared* capability (name, ladder level, cost rank, adapter identity);
the adapter function itself is a caller-supplied seam and is never invoked
here. The guarantees this layer owns:

- **Tiny default is a property of registration, not of the prompt.** The
  ladder's ``tiers`` input is derived from the registry: an unregistered
  tier is invisible to ``smallest_capability``, so the system cannot climb
  to a model it does not actually have. No local tiers registered -> the
  "tiny" system is a pure L0-L4 + L8 system, by construction.
- **Upward escalation is never automatic.** If the requested tier is not
  registered, the nearest *cheaper-or-equal* registered tier is offered
  (with a reason); going *up* in cost is a budget/human decision, and the
  layer refuses to make it.
- **Remote requires network** at the tier layer too, not only the ladder:
  a resolved remote tier with no network is refused, mirroring the ladder's
  ESCALATE rule so the two layers cannot drift apart.
- **Budget is checked, not spent.** A per-tier token/cost budget gate is
  evaluated before the tier is offered; exhaustion is a reason, not a
  silent downgrade.

Study source: Anam's "tiny but beast, all in 1" architecture brief
(2026-10-03) — gap #5 from the study of lola_cognition_ladder /
lola_cognitive_budget.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Mapping, Sequence

# ladder level -> the llm class of model tiers that can serve it.
_LEVEL_TIER = {"L5": "local", "L6": "stronger", "L7": "external"}
_MODEL_LEVELS = frozenset(_LEVEL_TIER)

UNREGISTERED = "UNREGISTERED"
NO_NETWORK = "NO_NETWORK"
BUDGET_EXHAUSTED = "BUDGET_EXHAUSTED"
NEAREST_AVAILABLE = "NEAREST_AVAILABLE"
RESOLVED = "RESOLVED"


@dataclass(frozen=True)
class ModelTier:
    """A declared model tier: what it is, where it sits, how much it costs.

    ``adapter_name`` identifies the runtime seam (a function name / import
    path the caller will bind); it is metadata, not a call. ``cost_rank``
    is an integer strictly increasing with capability — the ladder's
    "cheapest first" ordering over tiers is derived from it, so cost
    cannot be re-declared inconsistently per call site.
    """
    name: str
    ladder_level: str
    cost_rank: int
    adapter_name: str = "unbound"

    def __post_init__(self) -> None:
        if self.ladder_level not in _MODEL_LEVELS:
            raise ValueError(
                f"tier {self.name!r}: ladder_level must be one of "
                f"{sorted(_MODEL_LEVELS)}, got {self.ladder_level!r}")
        if not isinstance(self.cost_rank, int) or self.cost_rank < 0:
            raise ValueError(f"tier {self.name!r}: cost_rank must be an int >= 0")
        if not self.name:
            raise ValueError("tier name must be non-empty")


@dataclass(frozen=True)
class TierResolution:
    """Outcome of resolving a ladder decision to a concrete runnable tier."""
    status: str                 # RESOLVED | UNREGISTERED | NO_NETWORK | BUDGET_EXHAUSTED
    tier: ModelTier | None
    reason: str
    cheaper_alternative: ModelTier | None = None


class TierRegistry:
    """The set of model tiers this runtime actually declares.

    Registration is the *only* way a tier becomes visible to the ladder.
    Duplicate names or cost ranks are rejected: a registry with two tiers
    at the same cost rank makes "cheapest first" ambiguous, which is
    exactly the silent-fallback failure class this layer exists to remove.
    """

    def __init__(self, tiers: Sequence[ModelTier] = ()) -> None:
        seen: dict[str, int] = {}
        self._tiers: dict[str, ModelTier] = {}
        for tier in tiers:
            if tier.name in seen:
                raise ValueError(f"duplicate tier name: {tier.name!r}")
            if tier.cost_rank in seen.values():
                raise ValueError(f"duplicate cost_rank {tier.cost_rank} "
                                 f"(tiers must have strictly distinct costs)")
            seen[tier.name] = tier.cost_rank
            self._tiers[tier.name] = tier

    # -- introspection ---------------------------------------------------

    def names(self) -> tuple[str, ...]:
        return tuple(sorted(self._tiers, key=lambda n: self._tiers[n].cost_rank))

    def get(self, name: str) -> ModelTier | None:
        return self._tiers.get(name)

    def available_tiers(self) -> tuple[str, ...]:
        """Names to pass as the ladder's ``tiers`` argument, cheapest first."""
        return self.names()

    def by_level(self, ladder_level: str) -> tuple[ModelTier, ...]:
        if ladder_level not in _MODEL_LEVELS:
            return ()
        return tuple(t for t in self._tiers.values()
                     if t.ladder_level == ladder_level)

    def cheapest(self, ladder_level: str) -> ModelTier | None:
        levels = self.by_level(ladder_level)
        return min(levels, key=lambda t: t.cost_rank, default=None)

    # -- resolution ------------------------------------------------------

    def resolve(
        self,
        decision,
        *,
        network_available: bool = False,
        budget: Mapping[str, int] | None = None,
    ) -> TierResolution:
        """Map a ``LadderDecision`` to the concrete tier that should run.

        ``decision`` is anything with ``.level``, ``.llm_class``, ``.provider``
        (the ladder's dataclass is accepted as-is). ``budget`` maps tier
        name -> remaining cost units; a zero/negative remainder refuses the
        tier (the caller decides whether a different tier is affordable —
        this layer does not spend).
        """
        level = getattr(decision, "level", None)
        provider = getattr(decision, "provider", None)
        if level not in _MODEL_LEVELS:
            return TierResolution(
                status=UNREGISTERED, tier=None,
                reason=f"level {level!r} is not a model tier "
                       "(internal L0-L4 / human L8 / ESCALATE)")
        if not provider:
            return TierResolution(
                status=UNREGISTERED, tier=None,
                reason=f"level {level} decision carries no provider tier name")
        tier = self._tiers.get(provider)
        if tier is None:
            alt = self.nearest_available(decision,
                                         network_available=network_available)
            return TierResolution(
                status=UNREGISTERED, tier=None,
                reason=f"tier {provider!r} is not registered",
                cheaper_alternative=alt)
        if tier.ladder_level != level:
            return TierResolution(
                status=UNREGISTERED, tier=None,
                reason=f"tier {tier.name!r} is declared for {tier.ladder_level}, "
                       f"decision requests {level}")
        if tier.ladder_level == "L7" and not network_available:
            return TierResolution(
                status=NO_NETWORK, tier=None,
                reason=f"remote tier {tier.name!r} requires network "
                       "(mirrors the ladder's ESCALATE rule)")
        if budget is not None:
            remaining = budget.get(tier.name)
            if remaining is not None and remaining <= 0:
                return TierResolution(
                    status=BUDGET_EXHAUSTED, tier=None,
                    reason=f"tier {tier.name!r} budget exhausted "
                           f"({remaining} remaining)")
        return TierResolution(status=RESOLVED, tier=tier, reason="resolved")

    def nearest_available(self, decision, *,
                          network_available: bool = False) -> ModelTier | None:
        """The cheapest REGISTERED tier at the SAME ladder rung the request
        named, or None.

        The ladder authorizes a *rung* (L5/L6/L7), not a specific model or a
        dollar figure. So a same-rung substitution is within the
        authorization (still "small local model" / still "remote"), while a
        higher rung is not. The safety rule this layer enforces is therefore:
        **same rung, never a higher rung** — an L6 request with only L5
        registered gets None (escalation is a budget/human decision), never a
        silent L5 downgrade framed as a fix or an L7 upgrade.

        - no provider name -> None (nothing to base the rung on);
        - non-model rung (L0-L4/L8/ESCALATE) -> None;
        - L7 rung additionally requires ``network_available``.
        """
        level = getattr(decision, "level", None)
        if level not in _MODEL_LEVELS:
            return None
        if not getattr(decision, "provider", None):
            return None
        candidates = list(self.by_level(level))
        if level == "L7" and not network_available:
            candidates = []
        return min(candidates, key=lambda t: t.cost_rank, default=None)

    def within_budget(self, tier: ModelTier,
                      budget: Mapping[str, int]) -> bool:
        remaining = budget.get(tier.name)
        return remaining is None or remaining > 0


def resolve_decision(decision, registry: TierRegistry, *,
                     network_available: bool = False,
                     budget: Mapping[str, int] | None = None) -> TierResolution:
    """Convenience wrapper: ``registry.resolve(decision, ...)``."""
    return registry.resolve(decision, network_available=network_available,
                            budget=budget)


def run_model_tiers_smoke() -> dict:
    """Acceptance smoke: registry invariants + resolution rules, zero models.

    Passing proves the CONTRACT is sound (registration visibility, cheapest
    first, no upward escalation, network gate, budget gate). It does not
    prove any model is installed — adapters are caller-bound by design.
    """
    checks: list[dict] = []

    def check(name: str, passed: bool, detail: str = "") -> None:
        checks.append({"name": name, "passed": bool(passed), "detail": detail})

    tiny = ModelTier("tiny_local", "L5", 1, adapter_name="bind.local_small")
    large = ModelTier("large_local", "L6", 2, adapter_name="bind.local_large")
    remote = ModelTier("remote_optional", "L7", 3, adapter_name="bind.remote")

    reg = TierRegistry([remote, large, tiny])  # registered out of order

    check("available_tiers is cheapest-first regardless of registration order",
          reg.available_tiers() == ("tiny_local", "large_local", "remote_optional"),
          str(reg.available_tiers()))
    check("duplicate names rejected",
          _raises(ValueError, TierRegistry, [tiny, tiny]), "")
    check("duplicate cost ranks rejected",
          _raises(ValueError, TierRegistry,
                  [tiny, ModelTier("other", "L5", 1)]), "")
    check("non-model ladder level rejected at construction",
          _raises(ValueError, ModelTier, "x", "L9", 0), "")

    # a fake ladder decision carrying the ladder's field names
    class D:
        def __init__(self, level, llm_class, provider=None):
            self.level, self.llm_class, self.provider = level, llm_class, provider

    check("internal L1 decision is not a model tier",
          reg.resolve(D("L1", "none")).status == UNREGISTERED, "")
    check("ESCALATE decision is refused, not auto-served",
          reg.resolve(D("ESCALATE", "none")).status == UNREGISTERED, "")
    check("L5 request with a registered provider resolves to that tier",
          reg.resolve(D("L5", "local", "tiny_local")).status == RESOLVED
          and reg.resolve(D("L5", "local", "tiny_local")).tier is tiny, "")
    check("L5 request with an unregistered provider is refused",
          reg.resolve(D("L5", "local", "ghost")).status == UNREGISTERED, "")

    r = reg.resolve(D("L5", "local", "ghost"))
    check("unregistered same-rung request offers the registered tier at that rung",
          r.cheaper_alternative is tiny, str(r))

    # L6 requested but only large registered under a *different* name:
    # no same-tier-name resolution, and no UPWARD escalation either
    reg2 = TierRegistry([tiny])
    r2 = reg2.resolve(D("L6", "stronger", "large_local"))
    check("upward escalation is NEVER automatic (L6 with only L5 registered -> refused)",
          r2.status == UNREGISTERED and r2.cheaper_alternative is None,
          str(r2))
    # same level, cheaper registered: offered
    r3 = reg2.resolve(D("L5", "local", "large_alias"))
    check("same-level cheaper registered tier IS offered as alternative",
          r3.status == UNREGISTERED and r3.cheaper_alternative is tiny,
          str(r3))

    check("remote tier without network is refused (layer mirrors the ladder)",
          reg.resolve(D("L7", "external", "remote_optional")).status == NO_NETWORK, "")
    check("remote tier WITH network resolves",
          reg.resolve(D("L7", "external", "remote_optional"),
                      network_available=True).status == RESOLVED, "")
    check("level/provider mismatch is refused",
          reg.resolve(D("L5", "local", "remote_optional")).status == UNREGISTERED, "")

    r4 = reg.resolve(D("L5", "local", "tiny_local"), budget={"tiny_local": 0})
    check("exhausted budget refuses the tier with a reason",
          r4.status == BUDGET_EXHAUSTED and r4.tier is None, str(r4))
    check("positive budget passes",
          reg.resolve(D("L5", "local", "tiny_local"),
                      budget={"tiny_local": 7}).status == RESOLVED, "")

    # same-rung, never-higher-rung: an unrequested L5 name gets the registered
    # L5 tier; an unrequested L7 name gets the registered L7 tier (network on)
    alt = reg.nearest_available(D("L5", "local", "ghost"))
    check("nearest_available returns the registered tier at the requested rung",
          alt is tiny, "alt=" + (str(alt.name) if alt else "None"))
    alt7 = reg.nearest_available(D("L7", "external", "unlisted_remote"),
                                 network_available=True)
    check("nearest_available for an unlisted L7 name resolves to the registered L7 (same rung)",
          alt7 is remote, str(alt7))
    # ...but never a HIGHER rung: L6 request with no L6 registered -> None
    reg_l5_only = TierRegistry([tiny])
    check("nearest_available refuses to escalate to a higher rung (L6 w/ only L5 -> None)",
          reg_l5_only.nearest_available(D("L6", "stronger", "any")) is None, "")
    check("nearest_available for L7 without network is None",
          reg.nearest_available(D("L7", "external", "unlisted")) is None, "")

    passed = all(c["passed"] for c in checks)
    return {"passed": passed, "checks": checks,
            "mode": "MODEL-TIERS-SMOKE", "empirical_beast_claim": False}


def _raises(exc, fn, *a, **k):
    try:
        fn(*a, **k)
    except exc:
        return True
    except Exception:
        return False
    return False
