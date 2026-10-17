package com.msa.lola.engine

import com.msa.lola.privacy.PrivacyClassifier
import com.msa.lola.privacy.PrivacySensitivity

enum class RoutingMode { LOCAL_ONLY, AUTO, HYBRID, CLOUD }

/**
 * P43 — state-aware router (thread P19D).
 *
 * Replaces the `health().ready`-only provider selection with an ATTEMPT-based
 * policy over [ProviderState]:
 *
 *  - LOCAL_ONLY: the external list is NEVER touched — local first, and if local
 *    is down a controlled [NoProviderAvailable] error, never a silent cloud leak
 *    (privacy invariant, architecture §4/§9).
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
 * [pickExternal] returns providers that are NOT in a terminal-config state
 * (UNCONFIGURED / DISABLED / MISCONFIGURED) — i.e. worth attempting, including
 * CONFIGURED and the transient-downgraded states (they may recover).
 */
class IntelligenceRouter(
    private val local: LocalEngine,
    private val external: List<AIProvider> = emptyList(),
    private val hybridSynthesizer: HybridSynthesizer = HybridSynthesizer(),
    private val privacyClassifier: PrivacyClassifier = PrivacyClassifier(),
) {
    private fun pickExternal(): List<AIProvider> =
        external.filter {
            val st = (it as? OpenAiCompatibleProvider)?.state ?: ProviderState.READY
            st.isWorthAttempting
        }

    suspend fun generate(request: GenerateRequest, mode: RoutingMode, cancellation: Cancellation = Cancellation.NONE): GenerateResult {
        val localHealth = local.health()
        val candidates = pickExternal()

        // CLOUD (ChatGPT-API slice): the user EXPLICITLY chose cloud — it
        // answers first (priority order), local is the FALLBACK, never the
        // default. On cloud failure: if local is ready, answer locally with an
        // honest "cloud down → local" marker (never silent — needsRecheck +
        // provenance carry the truth); if local is down too, the typed error.
        // No privacy gate here: picking CLOUD IS the consent to upload.
        if (mode == RoutingMode.CLOUD) {
            if (candidates.isNotEmpty()) {
                var last: ProviderFailure? = null
                for (c in candidates) {
                    try {
                        return c.generate(request, cancellation)
                    } catch (e: Cancelled) {
                        throw e // P45: a Stop is not a provider to fail over
                    } catch (e: ProviderFailure) {
                        last = e
                    } catch (e: Throwable) {
                        last = classifyProviderFailure(e)
                    }
                }
                if (localHealth.ready) {
                    val local = local.generate(request, cancellation)
                    return local.copy(
                        evidenceState = "SINGLE_SOURCE",
                        provenance = listOf(local.provider),
                        needsRecheck = true,
                        text = "[cloud down → answered on-device]\n" + local.text,
                    )
                }
                throw last ?: NoProviderAvailable("Cloud providers could not answer (and local is down)")
            }
            throw NoProviderAvailable("Cloud mode: no provider configured — set a key in Provider")
        }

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
        // prompt keeps the normal AUTO cloud-fallback below. (LOCAL_ONLY never
        // reaches here — it's a network-DENY policy, not a preference.)
        val sensitivity = privacyClassifier.classify(request.prompt)
        if (sensitivity is PrivacySensitivity.Sensitive) {
            throw LocalPreferred(sensitivity.reasons)
        }

        if (candidates.isEmpty()) {
            throw NoProviderAvailable("No AI provider available (local down, no external configured)")
        }
        var last: ProviderFailure? = null
        for (c in candidates) {
            try {
                return c.generate(request, cancellation)
            } catch (e: Cancelled) {
                throw e // P45: a Stop is not a provider to fail over — propagate it
            } catch (e: ProviderFailure) {
                last = e
            } catch (e: Throwable) {
                last = classifyProviderFailure(e)
            }
        }
        throw last ?: NoProviderAvailable("No AI provider could answer")
    }
}