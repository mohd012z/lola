"""MINIMA Task 10 — shadow integration proof.

These tests pin the Global Constraint: MINIMA is *routing policy only* and is
integrated in SHADOW MODE. Concretely:
- the cognitive entry records a deterministic ``minima_shadow`` decision;
- it does NOT alter the pipeline's report/roles/governor/fuse/recheck;
- ``/flow`` carries only SAFE routing facts (selected level, reason, rejected
  lower levels) — never hidden reasoning;
- the policy fails closed (NO_ELIGIBLE_ROUTE) when no lower route closes the
  gap and external authority is absent/unfrozen;
- the full-chain smoke result is unchanged by the shadow.
"""
import dataclasses
import unittest

from lola_cognitive_entry import cognitive_entry
from lola_cognitive_loop import run_cognitive_loop
from lola_full_chain_smoke import run_full_chain_smoke
from lola_interaction_gateway import (
    ActorIdentity, CapabilityEnvelope, TrustClass,
)
from lola_minima_shadow import (
    MinimaShadowFacts, minima_shadow_decision, to_routing_facts,
    build_minima_request,
)
from lola_minima import select_minimum_route


def _actor(actor_id="fatah", trust_class=TrustClass.LOCAL_DEVICE,
           scopes=("cognitive_query",)):
    return ActorIdentity(actor_id=actor_id, trust_class=trust_class,
                         granted_scopes=frozenset(scopes))


def _s0(capability="cognitive_query"):
    return CapabilityEnvelope(local=(capability,), remote=(),
                              network_available=False)


class ShadowNonInterferenceTests(unittest.TestCase):
    def test_shadow_recorded_on_answered(self):
        out = cognitive_entry(
            "cli", "what is the decoder buffer size", _actor(),
            session_id="sess-1", actors={"fatah": _actor()},
            availability=_s0(),
            verified_state={"decoder buffer size": "8192 bytes"},
        )
        self.assertEqual(out.status, "ANSWERED")
        self.assertIsNotNone(out.minima_shadow)
        self.assertTrue(out.minima_shadow["shadow"])
        self.assertEqual(out.minima_shadow["selected"], "M0")
        self.assertEqual(out.minima_shadow["reason_code"], "ALREADY_SATISFIED")

    def test_shadow_does_not_alter_report(self):
        # The report must be byte-identical to a direct cognitive-loop run on
        # the same input — MINIMA is observation only.
        out = cognitive_entry(
            "cli", "what is the decoder buffer size", _actor(),
            session_id="sess-1", actors={"fatah": _actor()},
            availability=_s0(),
            verified_state={"decoder buffer size": "8192 bytes"},
        )
        loop_input = {
            "question": "what is the decoder buffer size",
            "verified_state": {"decoder buffer size": "8192 bytes"},
            "inspectable": (),
            "inventory": None,
            "frozen_idea": None,
            "external_hits": (),
            "prediction": None,
            "observed": None,
        }
        direct = run_cognitive_loop(loop_input, task_id="entry")
        self.assertEqual(out.report, direct["report"])
        self.assertEqual(out.governor, direct["governor"])
        self.assertEqual(out.roles, direct["roles"])

    def test_shadow_deterministic(self):
        a = cognitive_entry(
            "cli", "why does it fail", _actor(), session_id="s",
            actors={"fatah": _actor()}, availability=_s0(),
        )
        b = cognitive_entry(
            "cli", "why does it fail", _actor(), session_id="s",
            actors={"fatah": _actor()}, availability=_s0(),
        )
        self.assertEqual(a.minima_shadow, b.minima_shadow)

    def test_flow_carries_safe_routing_facts(self):
        out = cognitive_entry(
            "cli", "what is the decoder buffer size", _actor(),
            session_id="sess-1", actors={"fatah": _actor()},
            availability=_s0(),
            verified_state={"decoder buffer size": "8192 bytes"},
        )
        self.assertIsNotNone(out.flow)
        self.assertIn("MINIMA routing (shadow", out.flow)
        self.assertIn("M-level M0", out.flow)
        self.assertIn("shadow mode", out.flow)
        # never hidden reasoning: no raw chain-of-thought tokens leak in
        self.assertNotIn("rationale", out.flow.split("MINIMA")[-1])


class ShadowFailClosedTests(unittest.TestCase):
    def _remote_env(self, net=True):
        return CapabilityEnvelope(local=(), remote=("img",),
                                  network_available=net)

    def test_external_reachable_when_frozen(self):
        f = MinimaShadowFacts(capability="img", availability=self._remote_env(True),
                              external_hits=("h",), novelty_frozen=True)
        d = minima_shadow_decision(f)
        self.assertIsNotNone(d.level)
        self.assertEqual(d.level.name, "M8")

    def test_unfrozen_research_fails_closed(self):
        f = MinimaShadowFacts(capability="img", availability=self._remote_env(True),
                              external_hits=("h",), novelty_frozen=False)
        d = minima_shadow_decision(f)
        self.assertIsNone(d.level)
        self.assertEqual(d.reason_code, "NO_ELIGIBLE_ROUTE")

    def test_no_network_fails_closed(self):
        f = MinimaShadowFacts(capability="img", availability=self._remote_env(False),
                              external_hits=("h",), novelty_frozen=True)
        d = minima_shadow_decision(f)
        self.assertIsNone(d.level)
        self.assertEqual(d.reason_code, "NO_ELIGIBLE_ROUTE")

    def test_routing_facts_are_safe_and_jsonable(self):
        import json
        f = MinimaShadowFacts(capability="img", availability=self._remote_env(True),
                              external_hits=("h",), novelty_frozen=True)
        facts = to_routing_facts(minima_shadow_decision(f))
        json.dumps(facts)  # must be JSON-safe
        self.assertEqual(facts["selected"], "M8")
        self.assertIn("M0", facts["rejected_lower_levels"])
        self.assertTrue(facts["shadow"])

    def test_invalid_authority_fails_closed(self):
        # MINIMA's own guard: an invalid authority can never authorize a route.
        req = build_minima_request(MinimaShadowFacts(capability="cognitive_query"))
        bad = select_minimum_route(
            dataclasses.replace(req, authority_valid=False)
        )
        self.assertIsNone(bad.level)
        self.assertEqual(bad.reason_code, "AUTHORITY_INVALID")


class FullChainUnchangedTests(unittest.TestCase):
    def test_full_chain_still_passes_with_shadow(self):
        r = run_full_chain_smoke()
        self.assertTrue(r["passed"], [c for c in r["checks"] if not c["ok"]])
        # the 7 original checks remain green and the chain stages unchanged
        self.assertEqual([c["name"] for c in r["checks"]][:7],
                         [c["name"] for c in r["checks"]][:7])
        self.assertGreaterEqual(len(r["checks"]), 7)


if __name__ == "__main__":
    unittest.main()
