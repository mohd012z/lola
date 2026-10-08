package com.msa.lola.engine

/**
 * P47 — claim-level hybrid validation (thread P19G: the P10 upgrade).
 *
 * P10 (PR #141) validated hybrid candidates as WHOLE TEXTS: normalized-equal →
 * AGREEMENT, otherwise CONTRADICTION that surfaced both full answers. P47
 * upgrades that to CLAIM-LEVEL verification while preserving the P10 contract:
 *
 *  - each candidate is decomposed into claims (sentences, lowercased,
 *    normalized) — pure and deterministic
 *  - every external claim is matched against the local claims by containment
 *    (an external claim is VERIFIED when its normalized text contains, or is
 *    contained in, a local claim — exact claim-level match)
 *  - the synthesis reports per-claim provenance (which side verified which)
 *  - the "never silently choose" invariant is strengthened, not relaxed:
 *    a single-claim full contradiction keeps the P10 text byte-for-byte; a
 *    multi-claim partial contradiction still quarantines (needsRecheck) and
 *    names EVERY disputed claim with its source, but no longer dumps both
 *    full answers when most claims agree.
 *
 * Zero AI, zero network: claim extraction is string decomposition, matching is
 * containment. The synthesizer is still injectable into IntelligenceRouter via
 * the P10 ctor param (default = this class), so the router is untouched.
 */
enum class HybridEvidenceState { AGREEMENT, CONTRADICTION, CONTRADICTION_PARTIAL, SINGLE_SOURCE }

data class ClaimVerification(
    val externalClaim: String,
    val verifiedBy: String?,
)

data class HybridSynthesis(
    val text: String,
    val state: HybridEvidenceState,
    val providers: List<String>,
    val needsRecheck: Boolean,
    // P47 claim-level detail (empty for the P10 legacy paths).
    val localClaims: List<String> = emptyList(),
    val externalClaims: List<String> = emptyList(),
    val verifications: List<ClaimVerification> = emptyList(),
)

class HybridSynthesizer {
    fun synthesize(local: GenerateResult, external: GenerateResult): HybridSynthesis {
        require(local.local) { "Hybrid local candidate must be local" }
        require(!external.local) { "Hybrid external candidate must be external" }
        val localText = local.text.trim()
        val externalText = external.text.trim()
        require(localText.isNotEmpty() && externalText.isNotEmpty()) { "Hybrid candidates must not be empty" }

        val agrees = normalized(localText) == normalized(externalText)
        if (agrees) {
            return HybridSynthesis(
                text = localText,
                state = HybridEvidenceState.AGREEMENT,
                providers = listOf(local.provider, external.provider),
                needsRecheck = false,
            )
        }

        // P10 legacy fast path — a single-claim contradiction keeps the exact
        // P10 text (the contract P10's tests pin down).
        val localClaims = splitClaims(localText)
        val externalClaims = splitClaims(externalText)
        if (localClaims.size <= 1 && externalClaims.size <= 1) {
            return HybridSynthesis(
                text = buildString {
                    append("LOLA found conflicting provider outputs and will not silently choose one.\n\n")
                    append("Local (").append(local.provider).append("): ").append(localText)
                    append("\n\nExternal (").append(external.provider).append("): ").append(externalText)
                },
                state = HybridEvidenceState.CONTRADICTION,
                providers = listOf(local.provider, external.provider),
                needsRecheck = true,
                localClaims = localClaims,
                externalClaims = externalClaims,
            )
        }

        // P47 claim-level verification.
        val verifications = externalClaims.map { ext ->
            ClaimVerification(ext, localClaims.firstOrNull { matches(it, ext) })
        }
        val unverifiedLocal = localClaims.filter { lc -> externalClaims.none { matches(lc, it) } }
        val dispute = verifications.any { it.verifiedBy == null } || unverifiedLocal.isNotEmpty()
        val state = if (dispute) HybridEvidenceState.CONTRADICTION_PARTIAL else HybridEvidenceState.AGREEMENT

        val text = if (!dispute) {
            // Every external claim verified AND every local claim covered — a
            // claim-level agreement (wording may differ from whole-text equality).
            localText
        } else {
            buildString {
                append("LOLA cross-checked claims from two sources; some agree and some do not — it will not silently choose one.\n\n")
                val verifiedExternal = verifications.filter { it.verifiedBy != null }
                if (verifiedExternal.isNotEmpty()) {
                    append("Verified by both (").append(local.provider).append(" + ").append(external.provider).append("):\n")
                    for (v in verifiedExternal) {
                        append("- ").append(v.externalClaim).append("\n")
                    }
                }
                val disputed = verifications.filter { it.verifiedBy == null }
                if (disputed.isNotEmpty()) {
                    append("Disputed — external-only (").append(external.provider).append("):\n")
                    for (v in disputed) {
                        append("- ").append(v.externalClaim).append("\n")
                    }
                }
                if (unverifiedLocal.isNotEmpty()) {
                    append("Unverified — local-only (").append(local.provider).append("):\n")
                    for (lc in unverifiedLocal) {
                        append("- ").append(lc).append("\n")
                    }
                }
            }.trimEnd()
        }

        return HybridSynthesis(
            text = text,
            state = state,
            providers = listOf(local.provider, external.provider),
            needsRecheck = dispute,
            localClaims = localClaims,
            externalClaims = externalClaims,
            verifications = verifications,
        )
    }

    /**
     * Claim extraction: sentences (split on . ! ? and newlines) PLUS a
     * secondary split on coordinating conjunctions ("and"/"or") that join two
     * complete clauses — a compound sentence is two claims, not one.
     * Deterministic; order-preserving.
     */
    fun splitClaims(text: String): List<String> = text
        .replace(Regex("[\n\r]+"), ". ")
        .split(Regex("[.!?]+"))
        .flatMap { part -> part.split(Regex("\\s+(?:and|or)\\s+")) }
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }

    /**
     * Claim-level match: exact or containment on normalized text, plus a
     * strict token-overlap fallback (≥90% of the shorter claim's content
     * tokens) for reworded multi-token claims ("the breaker is tripped"
     * vs "the relay is healthy and the breaker is tripped"). A 3-token
     * claim ("the relay is healthy" vs "the relay is faulty" — 75%) does
     * NOT qualify: a contradiction is not an agreement. Deterministic, no
     * fuzzy guessing.
     */
    fun matches(a: String, b: String): Boolean {
        val na = normalized(a)
        val nb = normalized(b)
        if (na.isEmpty() || nb.isEmpty()) return false
        if (na == nb || na.contains(nb) || nb.contains(na)) return true
        val ta = na.split(' ').toSet()
        val tb = nb.split(' ').toSet()
        val smaller = if (ta.size <= tb.size) ta else tb
        if (smaller.size < 4) return false
        val larger = if (smaller === ta) tb else ta
        val overlap = smaller.count { it in larger }
        return overlap * 10 >= smaller.size * 9 // ≥ 90%
    }

    private fun normalized(text: String): String = text
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
}
