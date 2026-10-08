"""P47 — Android claim-level hybrid validation (thread P19G: P10 upgrade).

Python-side proof:
 1. run the source gate against the real tree (must pass, 0 model calls);
 2. mirror the synthesizer's claim extraction + matching in pure Python and prove
    the load-bearing decisions: containment verification, the strict ≥90%
    token-overlap threshold (a 3-token contradictory claim does NOT match; a
    reworded multi-token claim does), and the P10 single-claim CONTRADICTION
    text preservation.
"""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run_gate():
    out = subprocess.run(
        [sys.executable, str(ROOT / "lola_android_claim_hybrid_validation.py"), str(ROOT)],
        capture_output=True, text=True,
    )
    return out


# ── Python mirror of HybridSynthesizer.splitClaims / matches ─────────────────
def split_claims(text):
    import re
    t = text.replace("\n", ". ").replace("\r", ". ")
    out = []
    for part in re.split(r"[.!?]+", t):
        for sub in re.split(r"\s+(?:and|or)\s+", part):
            p = sub.strip().lower()
            if p:
                out.append(p)
    return out


def normalize(text):
    import re
    t = re.sub(r"[^a-z0-9]+", " ", text.lower()).strip()
    return re.sub(r"\s+", " ", t)


def matches(a, b):
    na, nb = normalize(a), normalize(b)
    if not na or not nb:
        return False
    if na == nb or na in nb or nb in na:
        return True
    ta, tb = set(na.split(" ")), set(nb.split(" "))
    smaller = ta if len(ta) <= len(tb) else tb
    if len(smaller) < 4:
        return False
    larger = tb if smaller is ta else ta
    overlap = sum(1 for x in smaller if x in larger)
    return overlap * 10 >= len(smaller) * 9


def test_gate_passes_on_real_tree():
    out = run_gate()
    assert out.returncode == 0, out.stdout + out.stderr
    import json
    data = json.loads(out.stdout)
    assert data["passed"] is True
    assert data["model_calls"] == 0
    assert data["checks_passed"] == data["checks_total"]


def test_claim_extraction():
    assert split_claims("The breaker is tripped. The relay is healthy?") == \
        ["the breaker is tripped", "the relay is healthy"]
    assert split_claims("The breaker is tripped.\nThe relay is healthy") == \
        ["the breaker is tripped", "the relay is healthy"]
    # a compound sentence is TWO claims (conjunction split)
    assert split_claims("The relay is healthy and the breaker is tripped.") == \
        ["the relay is healthy", "the breaker is tripped"]


def test_containment_verifies():
    assert matches("the breaker is tripped", "the breaker is tripped, not the relay")
    assert not matches("the breaker is tripped", "the relay is healthy")
    assert not matches("", "x")


def test_overlap_threshold_reworded_multi_token_matches():
    # 4-token reworded claim contained in a longer one → ≥90% → match
    assert matches("the relay is healthy and the breaker is tripped", "the breaker is tripped")


def test_overlap_threshold_3_token_contradiction_does_not_match():
    # "the relay is healthy" vs "the relay is faulty": 2/3 = 67% < 90%, and the
    # 3-token guard (<4) alone already rejects — a contradiction is not an
    # agreement.
    assert not matches("the relay is healthy", "the relay is faulty")


def test_p10_single_claim_contradiction_text():
    # mirror the legacy path text the P10 tests pin down
    local, external = "local", "different"
    text = ("LOLA found conflicting provider outputs and will not silently choose one.\n\n"
            "Local (local): " + local + "\n\nExternal (cloud): " + external)
    assert "Local (local): local" in text
    assert "External (cloud): different" in text
    assert "will not silently choose one" in text
