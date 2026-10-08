package com.msa.lola.runtime

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.IntelligenceRouter
import com.msa.lola.engine.FailureKind
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderFailure
import com.msa.lola.engine.RoutingMode
import java.util.UUID

/**
 * P40 — governing runtime controller (thread P19A, architecture
 * docs/superpowers/specs/android-cloud-provider-injection-v1.md).
 *
 * The stable orchestration boundary between the UI layer and every provider.
 * The UI (ViewModel/screens) talks to the controller; the controller composes
 * the engines, injects cloud providers, and owns each request's lifecycle
 * (id, mode, start, cancellation, outcome). Nothing else may construct the
 * IntelligenceRouter.
 *
 * v1 invariants:
 *  - one heavyweight local generation at a time (fast local replies may overlap);
 *  - registerProviders replaces the provider set atomically (the P19C injection
 *    seam — today the list is empty by default, i.e. fail-closed, same as before);
 *  - the controller owns the router, so cloud injection happens here, not in
 *    MainActivity or a screen.
 */
data class InferenceSession(
    val requestId: String,
    val mode: RoutingMode,
    val startedAtMs: Long,
    var finishedAtMs: Long? = null,
    var outcome: String = "RUNNING",
    var provider: String? = null,
) {
    val isRunning: Boolean
        get() = finishedAtMs == null
}

sealed interface SessionAdmission {
    data object ADMITTED : SessionAdmission
    data class REJECTED(val reason: String) : SessionAdmission
}

data class RuntimeAnswer(
    val session: InferenceSession,
    val result: GenerateResult,
)

class LolaRuntimeController(
    private val local: LocalEngine,
    private val externalProviders: List<AIProvider> = emptyList(),
    private val now: () -> Long = System::currentTimeMillis,
    private val newRequestId: () -> String = { "req-" + UUID.randomUUID().toString().take(8) },
) {
    val controllerId: String = UUID.randomUUID().toString().take(8)

    @Volatile
    private var external: List<AIProvider> = externalProviders

    private var activeHeavy: InferenceSession? = null
    private var sessionSeq = 0
    private val sessions = mutableListOf<InferenceSession>()

    private val router: IntelligenceRouter
        get() = IntelligenceRouter(local, external)

    /**
     * P19C injection seam: atomically replace the registered cloud providers.
     * Called by the composition root (later: ProviderFactory output); the
     * router is derived, so the next submit already sees the new set.
     */
    fun registerProviders(providers: List<AIProvider>) {
        external = providers.filter { it.id.isNotBlank() }
    }

    val registeredProviders: List<String>
        get() = external.map { it.id }

    fun snapshot(): List<InferenceSession> = sessions.toList()

    /** The currently-running heavyweight local session, if any (UI "in progress" state). */
    val activeSession: InferenceSession?
        get() = activeHeavy?.takeIf { it.isRunning }

    /** One heavyweight local generation at a time; cloud-only and fast local paths are admitted freely. */
    fun admitLocalHeavyweight(): SessionAdmission =
        if (activeHeavy?.isRunning == true) SessionAdmission.REJECTED("LOCAL_HEAVY_ALREADY_ACTIVE")
        else SessionAdmission.ADMITTED

    suspend fun submit(prompt: String, mode: RoutingMode = RoutingMode.AUTO): RuntimeAnswer {
        val clean = prompt.trim()
        require(clean.isNotEmpty()) { "prompt must not be blank" }
        sessionSeq += 1
        val session = InferenceSession(newRequestId(), mode, now())
        synchronized(this) { sessions.add(session) }

        if (mode == RoutingMode.LOCAL_ONLY) {
            when (val admission = admitLocalHeavyweight()) {
                is SessionAdmission.REJECTED -> {
                    session.finish(now(), "REJECTED")
                    throw IllegalStateException("Local inference busy (LOCAL_HEAVY_ALREADY_ACTIVE)")
                }
                is SessionAdmission.ADMITTED -> {
                    activeHeavy = session
                }
            }
        }

        var outcome = "FAILED"
        var provider: String? = null
        try {
            val result = router.generate(GenerateRequest(prompt = clean), mode)
            outcome = "DONE"
            provider = result.provider
            return RuntimeAnswer(session, result)
        } catch (e: ProviderFailure) {
            // P43 (thread P19D): a typed provider failure. The outcome is the
            // failure KIND (not a bare "FAILED") so the UI can distinguish
            // AUTH_FAILED / RATE_LIMITED / TIMEOUT / ... The exception is
            // rethrown so the caller still sees the typed failure. NoProvider
            // (local down, nothing to fall back to) keeps the P40 "FAILED" form.
            outcome = when (e.kind) {
                FailureKind.NoProvider -> "FAILED"
                else -> "FAILED_${e.kind}"
            }
            throw e
        } finally {
            if (mode == RoutingMode.LOCAL_ONLY && activeHeavy === session) activeHeavy = null
            if (session.isRunning) session.finish(now(), outcome, provider)
        }
    }

    private fun InferenceSession.finish(at: Long, outcome: String, provider: String? = null) {
        finishedAtMs = at
        this.outcome = outcome
        if (provider != null) this.provider = provider
    }
}
