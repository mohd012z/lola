package com.msa.lola.engine

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P47 — claim-level hybrid validation falsification (thread P19G: the P10
 * upgrade). Zero AI, zero network.
 *
 * Proves:
 *  - claim extraction is deterministic sentence decomposition
 *  - containment matching verifies a claim against a longer/more-specific
 *    counterpart (exact claim-level match, no fuzzy guessing)
 *  - a claim-level AGREEMENT (wording differs, all claims verified) returns the
 *    local text with dual provenance and NO recheck
 *  - a PARTIAL contradiction quarantines (needsRecheck, CONTRADICTION_PARTIAL)
 *    and names every disputed claim with its source — but does NOT dump both
 *    full answers when most claims agree
 *  - the P10 single-claim CONTRADICTION text is preserved byte-for-byte
 *  - per-claim provenance is reported (which side verified which)
 */
class HybridSynthesizerTest {

    private val synth = HybridSynthesizer()

    private fun local(text: String) =
        GenerateResult(text, "local", true)

    private fun external(text: String) =
        GenerateResult(text, "cloud", false)

    // ── claim extraction + matching (pure, deterministic) ───────────────────
    @Test fun claim_extraction_is_deterministic_sentence_decomposition() {
        val claims = synth.splitClaims("The breaker is tripped. The relay is healthy?")
        assertEquals(listOf("the breaker is tripped", "the relay is healthy"), claims)
        assertEquals(claims, synth.splitClaims("The breaker is tripped. The relay is healthy?"))
        // newlines are claim boundaries too
        assertEquals(
            listOf("the breaker is tripped", "the relay is healthy"),
            synth.splitClaims("The breaker is tripped.\nThe relay is healthy"),
        )
    }

    @Test fun containment_match_verifies_claim_level() {
        assertTrue(synth.matches("the breaker is tripped", "the breaker is tripped"))
        // a specific claim contained in a broader local claim → verified
        assertTrue(synth.matches("the breaker is tripped", "the breaker is tripped, not the relay"))
        // unrelated → not verified (no fuzzy guessing)
        assertFalse(synth.matches("the breaker is tripped", "the relay is healthy"))
        // empty never matches
        assertFalse(synth.matches("", "x"))
    }

    // ── claim-level agreement (the P10 upgrade) ─────────────────────────────
    @Test fun claim_level_agreement_returns_local_with_dual_provenance_no_recheck() = runTest {
        // wording differs (so whole-text equality is FALSE — P10 would have
        // called this a CONTRADICTION), but every external claim is verified by
        // a local claim and vice versa → a claim-level AGREEMENT.
        val r = synth.synthesize(
            local("The breaker is tripped. The relay is healthy."),
            external("The relay is healthy and the breaker is tripped."),
        )
        assertEquals(HybridEvidenceState.AGREEMENT, r.state)
        assertEquals("The breaker is tripped. The relay is healthy.", r.text)
        assertEquals(listOf("local", "cloud"), r.providers)
        assertFalse(r.needsRecheck)
        // per-claim provenance: every external claim was verified by local
        assertEquals(2, r.verifications.size)
        r.verifications.forEach { assertNotNull("every external claim must be verified", it.verifiedBy) }
    }

    @Test fun whole_text_agreement_is_still_agreement() = runTest {
        val r = synth.synthesize(local("The breaker is tripped."), external("The breaker is tripped."))
        assertEquals(HybridEvidenceState.AGREEMENT, r.state)
        assertFalse(r.needsRecheck)
    }

    // ── partial contradiction (the P19G core) ───────────────────────────────
    @Test fun partial_contradiction_quarantines_and_names_disputed_claims() = runTest {
        // one claim agrees, one contradicts:
        val r = synth.synthesize(
            local("The breaker is tripped. The relay is healthy."),
            external("The breaker is tripped. The relay is faulty."),
        )
        assertEquals(HybridEvidenceState.CONTRADICTION_PARTIAL, r.state)
        assertTrue(r.needsRecheck)
        assertEquals(listOf("local", "cloud"), r.providers)
        // names the agreed claim as verified by both
        assertTrue(r.text.contains("Verified by both"))
        assertTrue(r.text.contains("the breaker is tripped"))
        // names the disputed claim WITH ITS SOURCE (does not silently choose)
        assertTrue(r.text.contains("Disputed"))
        assertTrue(r.text.contains("The relay is faulty".lowercase()))
        assertTrue(r.text.contains("Unverified"))
        assertTrue(r.text.contains("the relay is healthy"))
        // per-claim provenance: exactly one external claim unverified
        val unverified = r.verifications.filter { it.verifiedBy == null }
        assertEquals(1, unverified.size)
        assertEquals("the relay is faulty", unverified.first().externalClaim)
        // NOT the P10 whole-answer dump: it does not print both full answers
        assertFalse(r.text.contains("Local (local):"))
        assertFalse(r.text.contains("External (cloud):"))
    }

    // ── the P10 contract is preserved byte-for-byte on the legacy path ──────
    @Test fun single_claim_contradiction_keeps_p10_text() = runTest {
        val r = synth.synthesize(local("local"), external("different"))
        assertEquals(HybridEvidenceState.CONTRADICTION, r.state)
        assertTrue(r.needsRecheck)
        assertEquals(
            "LOLA found conflicting provider outputs and will not silently choose one.\n\n" +
                "Local (local): local\n\nExternal (cloud): different",
            r.text,
        )
        assertEquals(listOf("local", "cloud"), r.providers)
    }

    // ── the router still surfaces the claim-level state ─────────────────────
    @Test fun router_hybrid_partial_contradiction_surfaces_claim_level_state() = runTest {
        class Local2 : LocalEngine {
            override val id = "local"
            override val isLocal = true
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun loadModel(path: String) = health()
            override suspend fun unload() {}
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
                GenerateResult("The breaker is tripped. The relay is healthy.", id, true)
        }
        class Cloud2 : AIProvider {
            override val id = "cloud"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "up")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
                GenerateResult("The breaker is tripped. The relay is faulty.", id, false)
        }
        val router = IntelligenceRouter(Local2(), listOf(Cloud2()))
        val result = router.generate(GenerateRequest("diagnose"), RoutingMode.HYBRID)
        assertEquals("CONTRADICTION_PARTIAL", result.evidenceState)
        assertEquals("lola-hybrid", result.provider)
        assertTrue(result.needsRecheck)
        assertTrue(result.text.contains("will not silently choose one"))
    }

    @Test fun router_hybrid_claim_level_agreement_needs_no_recheck() = runTest {
        class Local2 : LocalEngine {
            override val id = "local"
            override val isLocal = true
            override suspend fun health() = ProviderHealth(true, "ready")
            override suspend fun loadModel(path: String) = health()
            override suspend fun unload() {}
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
                GenerateResult("The breaker is tripped. The relay is healthy.", id, true)
        }
        class Cloud2 : AIProvider {
            override val id = "cloud"
            override val isLocal = false
            override suspend fun health() = ProviderHealth(true, "up")
            override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult =
                GenerateResult("The relay is healthy and the breaker is tripped.", id, false)
        }
        val router = IntelligenceRouter(Local2(), listOf(Cloud2()))
        val result = router.generate(GenerateRequest("diagnose"), RoutingMode.HYBRID)
        assertEquals("AGREEMENT", result.evidenceState)
        assertEquals(listOf("local", "cloud"), result.provenance)
        assertFalse(result.needsRecheck)
    }
}
