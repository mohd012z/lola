#!/usr/bin/env python3
"""P47 — Android claim-level hybrid validation gate (thread P19G: P10 upgrade).

Source-level, stdlib-only, zero model calls. Proves the hybrid synthesizer was
upgraded from WHOLE-TEXT to CLAIM-LEVEL verification without breaking the P10
contract:
  - the evidence-state enum gains CONTRADICTION_PARTIAL (whole-text
    AGREEMENT/CONTRADICTION/SINGLE_SOURCE unchanged)
  - claim extraction (splitClaims) + claim matching (matches: exact /
    containment / strict ≥90% token overlap for reworded multi-token claims)
  - per-claim provenance (ClaimVerification + verifications on HybridSynthesis)
  - the P10 "never silently choose" invariant is preserved: the single-claim
    CONTRADICTION text is kept byte-for-byte, and a partial contradiction still
    quarantines (needsRecheck) while naming every disputed claim with its source
  - the chat bridge quarantines CONTRADICTION_PARTIAL too
JVM falsification tests (extraction, matching, claim-level agreement, partial
contradiction, P10 text preservation, router surface) run in the Android APK job.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(base: Path, *parts) -> str:
    p = base.joinpath(*parts)
    return p.read_text(encoding="utf-8") if p.exists() else ""


def run_android_claim_hybrid_validation_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    src = base / "android/app/src"
    checks = []
    synth = _read(src, "main/java/com/msa/lola/engine/HybridSynthesizer.kt")
    brg = _read(src, "main/java/com/msa/lola/chat/LolaChatBridge.kt")
    tst = _read(src, "test/java/com/msa/lola/engine/HybridSynthesizerTest.kt")

    # 1. the enum: P10 states preserved + the new partial state
    checks.append(("evidence_state_keeps_p10",
                   "AGREEMENT, CONTRADICTION, CONTRADICTION_PARTIAL, SINGLE_SOURCE" in synth))
    # 2. claim extraction + matching (deterministic, no AI)
    checks.append(("claim_extraction_present", "fun splitClaims(text: String)" in synth))
    checks.append(("claim_extraction_compound_split",
                   "flatMap" in synth and "(?:and|or)" in synth))
    checks.append(("claim_matching_present", "fun matches(a: String, b: String): Boolean" in synth))
    checks.append(("claim_matching_strict_overlap",
                   "overlap * 10 >= smaller.size * 9" in synth and "smaller.size < 4" in synth))
    checks.append(("claim_matching_no_fabrication", "na == nb || na.contains(nb) || nb.contains(na)" in synth))
    # 3. per-claim provenance
    checks.append(("claim_verification_type", "data class ClaimVerification" in synth
                   and "val externalClaim: String" in synth and "val verifiedBy: String?" in synth))
    checks.append(("synthesis_carries_claims",
                   "val verifications: List<ClaimVerification>" in synth
                   and "val localClaims: List<String>" in synth
                   and "val externalClaims: List<String>" in synth))
    # 4. the never-silently-choose invariant (P10 preserved + strengthened)
    checks.append(("p10_contradiction_text_preserved",
                   "will not silently choose one" in synth and "Local (" in synth and "External (" in synth))
    checks.append(("partial_state_quarantined",
                   'state = if (dispute) HybridEvidenceState.CONTRADICTION_PARTIAL' in synth
                   and "needsRecheck = dispute" in synth))
    checks.append(("partial_names_disputed_with_source",
                   "Verified by both" in synth and "Disputed" in synth and "Unverified" in synth))
    # 5. the bridge quarantines the partial state
    checks.append(("bridge_quarantines_partial", "CONTRADICTION_PARTIAL" in brg))
    # 6. the falsification tests exist
    for t in [
        "claim_extraction_is_deterministic_sentence_decomposition",
        "claim_level_agreement_returns_local_with_dual_provenance_no_recheck",
        "partial_contradiction_quarantines_and_names_disputed_claims",
        "single_claim_contradiction_keeps_p10_text",
        "router_hybrid_partial_contradiction_surfaces_claim_level_state",
    ]:
        checks.append(("test_" + t, t in tst))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_claim_hybrid_validation",
        "phase": "P47 (thread P19G)",
        "architecture": "docs/superpowers/specs/android-cloud-provider-injection-v1.md",
        "model_calls": 0,
        "checks_total": len(checks),
        "checks_passed": sum(1 for _, ok in checks if ok),
        "passed": passed,
        "checks": [{"check": n, "ok": bool(ok)} for n, ok in checks],
    }


if __name__ == "__main__":
    result = run_android_claim_hybrid_validation_smoke(Path(sys.argv[1]) if len(sys.argv) > 1 else None)
    print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
    sys.exit(0 if result["passed"] else 1)
