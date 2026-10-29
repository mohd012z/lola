package com.msa.lola.engine

import com.msa.lola.privacy.PrivacyClassifier
import com.msa.lola.privacy.PrivacySensitivity

enum class RoutingMode { LOCAL_ONLY, AUTO, HYBRID }

/**
 * P43 — state-aware router (thread P19D), extended P49 (adaptive free-tier
 * routing, freellmapi study 2026-10-28 / M2 on-device).
 *
 * Replaces the `health().ready`-only provider selection with an ATTEMPT-based
 * policy over [ProviderState]:
 *
 *  - LOCAL_ONLY: the external list is NEVER touched — local first, and if local
 *    is down a controlled [NoProviderAvailable] error, never a silent cloud
 *    leak (privacy invariant, architecture §4/§9).
 *  - AUTO: local first when ready. When local is down, each external provider is
 *    ATTEMPTED in order — a CONFIGURED (not-yet-verified) provider is attempted
 *    because the user explicitly chose cloud-fallback, and the typed
 *    [ProviderFailure] it returns is handled (state transitions happen inside the
 *    provider). We move to the next provider on failure; if all fail, a typed
 *    error — never a raw `check()`/`error()` crash.
 *  - HYBRID: local is the source of truth (must be ready); external is advisory,
 *    and an advisory failure degrades to single-source (no crash). P47 (thread
 *    P19G): the [HybridSynthesizer] validates at CLAIM level — per-claim
 *    provenance, a partial-contradiction state, and the P10 "never silently
 *    choose" invariant (kept byte-for-byte on the single-claim path).
 *
 * P49 — the cloud fallback is now ADAPTIVE (the freellmapi router mechanisms,
 * ported on-device; yawo/freellmapi-proxy server-rs router.rs + tashfeenahmed/
 * freellmapi bandit+cooldown engine):
 *  1. **Penalty ordering** — [pickExternal] returns providers sorted by
 *     ([AdaptivePenalty] weight, original index). A provider that 429s gets
 *     [AdaptivePenalty.PENALTY_RATE_LIMITED] + a cooldown; transient failures
 *     (5xx / timeout / no-network) a smaller penalty; success erodes it; it
 *     DECAYS over time so a recovered free tier is re-earned, not permanently
 *     demoted.
 *  2. **Cooldown skip** — a provider in cooldown is not attempted this round.
 *  3. **Quota pacing** — a per-provider [QuotaGuard] (RPM/TPM/RPD/TPD) rejects
 *     OUR OWN request BEFORE the socket when a window is exhausted (typed
 *     [RateLimited], no network, no server 429 spent).
 *
 * [pickExternal] returns providers that are NOT in a terminal-config state
 * (UNCONFIGURED / DISABLED / MISCONFIGURED) and NOT in cooldown — i.e. worth
 * attempting, including CONFIGURED and the transient-downgraded states (they
 * may recover), ordered by accumulated penalty.
 *
 * Adaptive state (penalties + quota windows) lives in the companion-object
 * registries — process lifetime — because the controller rebuilds this router
 * per request (P40 `IntelligenceRouter(local, external)` derived ownership is
 * preserved), and adaptation must persist ACROSS requests within the session.
 */
class IntelligenceRouter(
    private val local: LocalEngine,
    private val external: List<AIProvider> = emptyList(),
    private val hybridSynthesizer: HybridSynthesizer = HybridSynthesizer(),
    private val privacyClassifier: PrivacyClassifier = PrivacyClassifier(),
) {
    companion object {
        private val penaltyRegistry = HashMap<String, AdaptivePenalty>()
        private val quotaRegistry = HashMap<String, QuotaGuard>()

        /** Forget all adaptive state (app restart / reconfigure / tests). */
        fun resetPenalties() {
            synchronized(penaltyRegistry) { penaltyRegistry.clear() }
            synchronized(quotaRegistry) { quotaRegistry.clear() }
        }

        /** Register (or fetch) the [AdaptivePenalty] for a provider id. */
        fun penaltyFor(id: String): AdaptivePenalty =
            synchronized(penaltyRegistry) { penaltyRegistry.getOrPut(id) { AdaptivePenalty() } }

        /** Register a [QuotaGuard] for a provider id (per-provider pacing). */
        fun noteQuota(id: String, guard: QuotaGuard): QuotaGuard =
            synchronized(quotaRegistry) { quotaRegistry[id] = guard; guard }

        fun quotaFor(id: String): QuotaGuard? =
            synchronized(quotaRegistry) { quotaRegistry[id] }

        /** Drop a provider's adaptive state (on unregister / reconfigure). */
        fun forget(id: String) {
            synchronized(penaltyRegistry) { penaltyRegistry.remove(id) }
            synchronized(quotaRegistry) { quotaRegistry.remove(id) }
        }
    }

    /**
     * P49: attempt order for the cloud fallback — worth-attempting providers,
     * NOT in cooldown, sorted by (penalty, original index).
     */
    fun pickExternal(): List<AIProvider> =
        external.mapIndexed { i, p -> i to p }.filter { (_, p) ->
            val st = (p as? OpenAiCompatibleProvider)?.state ?: ProviderState.READY
            st.isWorthAttempting
        }
            .filter { (_, p) -> !penaltyFor(p.id).inCooldown() }
            .sortedWith(compareBy({ penaltyFor(it.second.id).value }, { it.first }))
            .map { it.second }

    /** Record a failure's penalty on the provider. */
    private fun recordFailure(providerId: String, kind: FailureKind) {
        val p = penaltyFor(providerId)
        when (kind) {
            FailureKind.RateLimited -> p.onRateLimited()
            FailureKind.Timeout, FailureKind.ServerFailure,
            FailureKind.NetworkUnavailable -> p.onTransient()
            else -> Unit // auth/misconfig: terminal-config territory (state handles it)
        }
    }

    /**
     * P49: the cloud fallback loop — quota check → attempt → typed-failure
     * recording → next candidate. Returns the first successful [GenerateResult]
     * or throws the last [ProviderFailure] (typed, never a raw crash). A
     * candidate rejected by its OWN quota guard is paced (no socket) and the
     * loop moves on.
     */
    private suspend fun routeExternal(
        request: GenerateRequest,
        candidates: List<AIProvider>,
        cancellation: Cancellation,
    ): GenerateResult {
        val est = QuotaGuard.estimateTokens(
            request.prompt + request.messages.sumOf { m -> m.content.length }
        )
        var last: ProviderFailure? = null
        for (c in candidates) {
            val guard = quotaFor(c.id)
            if (guard != null && !guard.tryAcquire(est)) {
                penaltyFor(c.id).onRateLimited()
                last = RateLimited("provider '${c.id}' local quota window exhausted (pre-network)")
                continue
            }
            try {
                val result = c.generate(request, cancellation)
                penaltyFor(c.id).onSuccess()
                return result
            } catch (e: Cancelled) {
                throw e // P45: a Stop is not a provider to fail over — propagate it
            } catch (e: ProviderFailure) {
                recordFailure(c.id, e.kind)
                last = e
            } catch (e: Throwable) {
                last = classifyProviderFailure(e)
                recordFailure(c.id, last.kind)
            }
        }
        throw last ?: NoProviderAvailable("No AI provider could answer")
    }

    suspend fun generate(request: GenerateRequest, mode: RoutingMode, cancellation: Cancellation = Cancellation.NONE): GenerateResult {
        val localHealth = local.health()
        val candidates = pickExternal()

        if (localHealth.ready) {
            val first = local.generate(request, cancellation)
            if (mode != RoutingMode.HYBRID) return first
            val adviser = candidates.firstOrNull { it.health().ready } ?: return first.copy(
                evidenceState = "SINGLE_SOURCE",
                provenance = listOf(first.provider),
                needsRecheck = true,
            )
            val advisory = try {
                adviser.generate(request, cancellation)
            } catch (_: Throwable) {
                return first.copy(
                    evidenceState = "SINGLE_SOURCE",
                    provenance = listOf(first.provider),
                    needsRecheck = true,
                )
            }
            val synthesis = hybridSynthesizer.synthesize(first, advisory)
            return GenerateResult(
                text = synthesis.text,
                provider = "lola-hybrid",
                local = false,
                evidenceState = synthesis.state.name,
                provenance = synthesis.providers,
                needsRecheck = synthesis.needsRecheck,
            )
        }

        // Local unavailable.
        if (mode == RoutingMode.LOCAL_ONLY) {
            throw NoProviderAvailable("Local engine unavailable (LOCAL_ONLY; no cloud fallback)")
        }

        // P44 (architecture §3.4/§9.4): the AUTO privacy policy. When local is
        // down, a SENSITIVE prompt is local-preferred — it is NOT silently
        // uploaded to a cloud provider; a controlled LocalPreferred outcome is
        // returned (the UI shows WHY + offers Send-to-cloud / Retry). A NORMAL
        // prompt keeps the normal AUTO cloud-fallback below.
        val sensitivity = privacyClassifier.classify(request.prompt)
        if (sensitivity is PrivacySensitivity.Sensitive) {
            throw LocalPreferred(sensitivity.reasons)
        }

        if (candidates.isEmpty()) {
            throw NoProviderAvailable("No AI provider available (local down, no external configured)")
        }
        return routeExternal(request, candidates, cancellation)
    }
}
