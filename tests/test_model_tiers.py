"""Tests for lola_model_tiers — the L5/L6/L7 tier dispatch contract.

Study source: "tiny but beast, all in 1" (2026-10-03), gap #5: the ladder
decides a level but nothing wires it to a concrete runnable tier. These
tests pin the contract: registration = visibility, cheapest first, NO
upward auto-escalation, network gate, budget gate, zero model calls.
"""
from __future__ import annotations

import unittest

from lola_model_tiers import (
    BUDGET_EXHAUSTED, ModelTier, NO_NETWORK, RESOLVED, TierRegistry, UNREGISTERED,
    _raises, run_model_tiers_smoke,
)


class _D:
    """Minimal stand-in with the LadderDecision field names."""

    def __init__(self, level, llm_class, provider=None):
        self.level, self.llm_class, self.provider = level, llm_class, provider


def _std_registry():
    tiny = ModelTier("tiny_local", "L5", 1)
    large = ModelTier("large_local", "L6", 2)
    remote = ModelTier("remote_optional", "L7", 3)
    return TierRegistry([remote, large, tiny]), tiny, large, remote


class ModelTierShapeTests(unittest.TestCase):
    def test_valid_tier(self):
        t = ModelTier("tiny_local", "L5", 1, adapter_name="bind.x")
        self.assertEqual(t.ladder_level, "L5")

    def test_rejects_non_model_level(self):
        for level in ("L0", "L1", "L8", "ESCALATE", "L9"):
            self.assertTrue(
                _raises(ValueError, ModelTier, "t", level, 1),
                f"level {level} should be rejected")

    def test_rejects_bad_cost_rank(self):
        self.assertTrue(_raises(ValueError, ModelTier, "t", "L5", -1))
        self.assertTrue(_raises(ValueError, ModelTier, "t", "L5", "cheap"))

    def test_rejects_empty_name(self):
        self.assertTrue(_raises(ValueError, ModelTier, "", "L5", 1))


class RegistryInvariantTests(unittest.TestCase):
    def test_duplicate_name_rejected(self):
        tiny = ModelTier("tiny_local", "L5", 1)
        self.assertTrue(_raises(ValueError, TierRegistry, [tiny, tiny]))

    def test_duplicate_cost_rank_rejected(self):
        self.assertTrue(_raises(
            ValueError, TierRegistry,
            [ModelTier("a", "L5", 1), ModelTier("b", "L6", 1)]))

    def test_available_tiers_cheapest_first(self):
        reg, _, _, _ = _std_registry()
        self.assertEqual(reg.available_tiers(),
                         ("tiny_local", "large_local", "remote_optional"))

    def test_by_level_and_cheapest(self):
        reg, tiny, large, remote = _std_registry()
        self.assertEqual(reg.by_level("L5"), (tiny,))
        self.assertIs(reg.cheapest("L6"), large)
        self.assertIsNone(reg.cheapest("L4"))


class ResolutionTests(unittest.TestCase):
    def test_internal_level_is_not_a_model_tier(self):
        reg, *_ = _std_registry()
        self.assertEqual(reg.resolve(_D("L1", "none")).status, UNREGISTERED)
        self.assertEqual(reg.resolve(_D("L0", "none")).status, UNREGISTERED)
        self.assertEqual(reg.resolve(_D("L8", "none")).status, UNREGISTERED)
        self.assertEqual(reg.resolve(_D("ESCALATE", "none")).status, UNREGISTERED)

    def test_model_level_without_provider_is_refused(self):
        reg, *_ = _std_registry()
        self.assertEqual(reg.resolve(_D("L5", "local")).status, UNREGISTERED)

    def test_registered_provider_resolves(self):
        reg, tiny, _, _ = _std_registry()
        r = reg.resolve(_D("L5", "local", "tiny_local"))
        self.assertEqual(r.status, RESOLVED)
        self.assertIs(r.tier, tiny)

    def test_unregistered_provider_refused(self):
        reg, *_ = _std_registry()
        r = reg.resolve(_D("L5", "local", "ghost"))
        self.assertEqual(r.status, UNREGISTERED)
        self.assertIsNone(r.tier)

    def test_level_provider_mismatch_refused(self):
        reg, *_ = _std_registry()
        # remote_optional is an L7 tier; asking L5 for it must not resolve
        self.assertEqual(reg.resolve(_D("L5", "local", "remote_optional")).status,
                         UNREGISTERED)

    def test_no_upward_auto_escalation(self):
        """The core safety rule: a missing expensive tier is NEVER filled by
        a more expensive one, and a missing level with only cheaper levels
        registered has no same-level alternative (None -> caller decides)."""
        reg, *_ = _std_registry()
        # request L6 by a name only rank-1 tier would answer: no L6 cheaper
        reg2 = TierRegistry([ModelTier("tiny_local", "L5", 1)])
        r = reg2.resolve(_D("L6", "stronger", "large_local"))
        self.assertEqual(r.status, UNREGISTERED)
        self.assertIsNone(r.cheaper_alternative)

    def test_same_level_cheaper_alternative_offered(self):
        reg2 = TierRegistry([ModelTier("tiny_local", "L5", 1)])
        r = reg2.resolve(_D("L5", "local", "some_other_l5"))
        self.assertEqual(r.status, UNREGISTERED)
        self.assertEqual(r.cheaper_alternative.name, "tiny_local")

    def test_remote_requires_network(self):
        reg, *_ = _std_registry()
        self.assertEqual(
            reg.resolve(_D("L7", "external", "remote_optional")).status, NO_NETWORK)
        self.assertEqual(
            reg.resolve(_D("L7", "external", "remote_optional"),
                        network_available=True).status, RESOLVED)

    def test_budget_gate(self):
        reg, tiny, _, _ = _std_registry()
        r = reg.resolve(_D("L5", "local", "tiny_local"), budget={"tiny_local": 0})
        self.assertEqual(r.status, BUDGET_EXHAUSTED)
        self.assertIsNone(r.tier)
        self.assertEqual(
            reg.resolve(_D("L5", "local", "tiny_local"),
                        budget={"tiny_local": 1}).status, RESOLVED)
        # budget entries for OTHER tiers do not block this one
        self.assertEqual(
            reg.resolve(_D("L5", "local", "tiny_local"),
                        budget={"large_local": 0}).status, RESOLVED)

    def test_nearest_available_same_rung_only(self):
        reg, tiny, large, remote = _std_registry()
        # an unlisted L5 name -> the registered L5 tier (same rung, in-bounds)
        self.assertIs(reg.nearest_available(_D("L5", "local", "unlisted")), tiny)
        # an unlisted L7 name with network -> the registered L7 tier
        self.assertIs(
            reg.nearest_available(_D("L7", "external", "unlisted"),
                                  network_available=True), remote)
        # L7 without network -> None
        self.assertIsNone(
            reg.nearest_available(_D("L7", "external", "unlisted"),
                                  network_available=False))
        # a L6 request with NO L6 registered -> None (never escalates to L7,
        # and never silently downgrades to L5 as a "fix")
        reg2 = TierRegistry([tiny])
        self.assertIsNone(reg2.nearest_available(_D("L6", "stronger", "any")))
        # no provider name -> None
        self.assertIsNone(reg.nearest_available(_D("L5", "local")))
        # non-model rung -> None
        self.assertIsNone(reg.nearest_available(_D("L1", "none", "x")))


class SmokeTests(unittest.TestCase):
    def test_smoke_passes(self):
        r = run_model_tiers_smoke()
        self.assertTrue(r["passed"],
                        "; ".join(c["name"] for c in r["checks"] if not c["passed"]))
        self.assertGreaterEqual(len(r["checks"]), 15)
        self.assertFalse(r["empirical_beast_claim"])


if __name__ == "__main__":
    unittest.main()
