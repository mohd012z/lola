#!/usr/bin/env python3
"""P47 RED probe — Android claim-level hybrid validation (thread P19G, P10 upgrade).

Before P47 the hybrid synthesizer compared candidates as WHOLE TEXTS
(normalized-equal → AGREEMENT, else CONTRADICTION surfacing both full answers).
After P47 it verifies CLAIM BY CLAIM: each candidate is decomposed into claims,
external claims are matched against local claims (exact/containment + a strict
≥90% token-overlap fallback for reworded claims), the synthesis carries per-claim
provenance, and a partial contradiction quarantines (needsRecheck,
CONTRADICTION_PARTIAL) while naming every disputed claim with its source — the
P10 "never silently choose" invariant is preserved (the single-claim CONTRADICTION
text is kept byte-for-byte) and strengthened.
"""
import sys
from pathlib import Path

root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
M = root / "android/app/src/main/java/com/msa/lola"
T = root / "android/app/src/test/java/com/msa/lola"
gaps = []


def rd(p):
    return p.read_text(encoding="utf-8") if p.exists() else ""


synth = rd(M / "engine/HybridSynthesizer.kt")
if not synth:
    gaps.append("engine/HybridSynthesizer.kt absent")
else:
    for n in [
        "enum class HybridEvidenceState { AGREEMENT, CONTRADICTION, CONTRADICTION_PARTIAL, SINGLE_SOURCE }",
        "data class ClaimVerification",
        "val verifications: List<ClaimVerification>",
        "fun splitClaims(text: String)",
        "fun matches(a: String, b: String): Boolean",
        "overlap * 10 >= smaller.size * 9",
        "CONTRADICTION_PARTIAL",
        "Verified by both",
        "Disputed",
        "Unverified",
    ]:
        if n not in synth:
            gaps.append(f"HybridSynthesizer: missing {n!r}")
    # the P10 legacy path must be preserved (never silently choose, byte-for-byte)
    if "Local (" not in synth or "will not silently choose one" not in synth:
        gaps.append("HybridSynthesizer: P10 CONTRADICTION text must be preserved")

brg = rd(M / "chat/LolaChatBridge.kt")
if "CONTRADICTION_PARTIAL" not in brg:
    gaps.append("LolaChatBridge: quarantined must cover CONTRADICTION_PARTIAL")

ft = rd(T / "engine/HybridSynthesizerTest.kt")
if not ft:
    gaps.append("engine/HybridSynthesizerTest.kt absent")
else:
    for t in [
        "claim_extraction_is_deterministic_sentence_decomposition",
        "claim_level_agreement_returns_local_with_dual_provenance_no_recheck",
        "partial_contradiction_quarantines_and_names_disputed_claims",
        "single_claim_contradiction_keeps_p10_text",
        "router_hybrid_partial_contradiction_surfaces_claim_level_state",
    ]:
        if t not in ft:
            gaps.append(f"HybridSynthesizerTest: missing {t!r}")

if gaps:
    print("RED — gaps for P47 (claim-level hybrid validation):")
    for g in gaps:
        print(" - " + g)
    sys.exit(1)
print("GREEN — P47 claim-level hybrid validation wired (architecture P19G)")
sys.exit(0)
