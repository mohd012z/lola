package com.msa.lola.runtime

import com.msa.lola.brain.BrainToolAgent
import com.msa.lola.brain.BrainToolAnswer
import com.msa.lola.cee.CeeEngine
import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.AgentEvent
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.Cancelled
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.IntelligenceRouter
import com.msa.lola.engine.FailureKind
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.NoProviderAvailable
import com.msa.lola.engine.ProviderFailure
import com.msa.lola.engine.ProviderHealth
import com.msa.lola.engine.RoutingMode
import com.msa.lola.inspector.InspectionResult
import com.msa.lola.inspector.InspectionDecision
import com.msa.lola.observer.TaskEvent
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
    val inspection: InspectionResult? = null,
)

class LolaRuntimeController(
    private val local: LocalEngine,
    private val externalProviders: List<AIProvider> = emptyList(),
    private val now: () -> Long = System::currentTimeMillis,
    private val newRequestId: () -> String = { "req-" + UUID.randomUUID().toString().take(8) },
    // P46 (thread P19F): the CEE / LCF Runtime — the FIRST local tier. Present-
    // but-empty by default (fail-closed): with no CEE the routing behavior is
    // byte-for-byte the P40–P45 behavior. "CEE → GGUF → cloud, only if all local
    // unavailable."
    private val cee: CeeEngine? = null,
) {
    val controllerId: String = UUID.randomUUID().toString().take(8)
    private val taskMonitor = TaskExecutionMonitor(now)
    private val recovery = com.msa.lola.engine.ProviderRecoveryPolicy(now)

    fun providerCooldownMs(id: String): Long = recovery.cooldownRemainingMs(id)

    /** Sanitized task metadata for a compact diagnostic screen. */
    fun taskEvents(taskId: String? = null): List<TaskEvent> = taskMonitor.events(taskId)
    fun taskPhase(taskId: String): TaskPhase? = taskMonitor.phase(taskId)

    @Volatile
    private var external: List<AIProvider> = externalProviders

    /**
     * P45 (thread P19E): the session currently in flight, plus its cancellation
     * token. `stopCurrent()` cancels the token (the transport aborts the socket);
     * `cancelAll()` is the screen-close/rotation path (same set in v1 — one
     * request in flight, heavy local serialized by admission).
     */
    @Volatile
    var activeSession: InferenceSession? = null
        private set

    @Volatile
    private var activeToken: Cancellation? = null

    private var activeHeavy: InferenceSession? = null
    private var sessionSeq = 0
    private val sessions = mutableListOf<InferenceSession>()

    private val router: IntelligenceRouter
        get() = IntelligenceRouter(local, external, recovery = recovery)

    /**
     * P19C injection seam: atomically replace the registered cloud providers.
     * Called by the composition root (later: ProviderFactory output); the
     * router is derived, so the next submit already sees the new set.
     */
    fun registerProviders(providers: List<AIProvider>) {
        external = providers.filter { it.id.isNotBlank() }
        recovery.reset() // New credentials/configuration allow a new attempt.
    }

    val registeredProviders: List<String>
        get() = external.map { it.id }

    fun snapshot(): List<InferenceSession> = sessions.toList()

    /**
     * P45: stop the in-flight generation. Returns false when nothing is running
     * (a double-Stop is a no-op, not an error). The transport sees the abort;
     * the session outcome becomes CANCELLED; a response that was already on its
     * way updates nothing (stale-safe — see the CANCELLED catch below).
     */
    fun stopCurrent(): Boolean {
        val token = activeToken ?: return false
        activeSession?.let { taskMonitor.stopRequested(it.requestId) }
        token.cancel()
        return true
    }

    /** P45: cancel everything in flight — the screen-close / rotation path. */
    fun cancelAll() {
        activeToken?.cancel()
    }

    /** One heavyweight local generation at a time; cloud-only and fast local paths are admitted freely. */
    fun admitLocalHeavyweight(): SessionAdmission =
        if (activeHeavy?.isRunning == true) SessionAdmission.REJECTED("LOCAL_HEAVY_ALREADY_ACTIVE")
        else SessionAdmission.ADMITTED

    suspend fun submit(prompt: String, mode: RoutingMode = RoutingMode.AUTO): RuntimeAnswer {
        val clean = prompt.trim()
        require(clean.isNotEmpty()) { "prompt must not be blank" }
        sessionSeq += 1
        val session = InferenceSession(newRequestId(), mode, now())
        // P45: one cancellation token per request. Stop / model-switch /
        // screen-close cancel THIS session's token; the transport aborts on it.
        val token = Cancellation()
        synchronized(this) {
            sessions.add(session)
            activeSession = session
            activeToken = token
        }

        taskMonitor.begin(session.requestId, "chat")

        if (mode == RoutingMode.LOCAL_ONLY) {
            when (val admission = admitLocalHeavyweight()) {
                is SessionAdmission.REJECTED -> {
                    session.finish(now(), "REJECTED")
                    taskMonitor.finish(session.requestId, "REJECTED")
                    synchronized(this) { clearActiveIf(session) }
                    throw IllegalStateException("Local inference busy (LOCAL_HEAVY_ALREADY_ACTIVE)")
                }
                is SessionAdmission.ADMITTED -> {
                    activeHeavy = session
                }
            }
        }

        var outcome = "FAILED"
        var provider: String? = null
        var inspection: InspectionResult? = null
        try {
            // P46 (thread P19F): the CEE / LCF Runtime is the FIRST local tier.
            // LOCAL_ONLY = network-DENY, so the deterministic CEE is tried before
            // the router; it answers only when the prompt maps to validated store
            // content, otherwise it falls through to the router (GGUF, then a
            // controlled NoProvider). A sensitive prompt answered by the CEE
            // never reaches a cloud provider — the privacy invariant holds.
            if (mode == RoutingMode.LOCAL_ONLY) {
                val c = cee
                if (c != null && c.isApplicable(clean)) {
                    val result = c.generate(GenerateRequest(prompt = clean), token)
                    if (token.cancelled) throw Cancelled("user stopped")
                    inspection = taskMonitor.inspect(session.requestId, result.text, result.needsRecheck)
                    outcome = if (inspection.decision == InspectionDecision.REJECT) "REJECTED" else "DONE"
                    provider = result.provider
                    return RuntimeAnswer(session, result, inspection)
                }
            }
            val result = router.generate(GenerateRequest(prompt = clean), mode, token)
            if (token.cancelled) throw Cancelled("user stopped")
            inspection = taskMonitor.inspect(session.requestId, result.text, result.needsRecheck)
            outcome = if (inspection.decision == InspectionDecision.REJECT) "REJECTED" else "DONE"
            provider = result.provider
            return RuntimeAnswer(session, result, inspection)
        } catch (e: java.util.concurrent.CancellationException) {
            outcome = "CANCELLED"
            throw e
        } catch (e: Cancelled) {
            // P45 (thread P19E): the transport was aborted mid-generation. The
            // session is CANCELLED (not FAILED — the user stopped it, nothing
            // broke), and no stale response can overwrite this: `finish` below is
            // guarded by `isRunning`, and this catch runs before the finally.
            outcome = "CANCELLED"
            throw e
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
            synchronized(this) { clearActiveIf(session) }
            if (token.cancelled && outcome == "DONE") outcome = "CANCELLED"
            taskMonitor.finish(session.requestId, outcome)
            if (session.isRunning) session.finish(now(), outcome, provider)
        }
    }

    private fun clearActiveIf(session: InferenceSession) {
        if (activeSession === session) {
            activeSession = null
            activeToken = null
        }
    }

    private fun InferenceSession.finish(at: Long, outcome: String, provider: String? = null) {
        finishedAtMs = at
        this.outcome = outcome
        if (provider != null) this.provider = provider
    }

    /**
     * Phase A — agent mode. The user-facing "let lola call tools" path:
     * a cloud provider orchestrates the answer with lola's REAL tools
     * ([BrainToolAgent] — `local_answer` delegates to the on-device engine,
     * `recall` reads conversation memory), so heavy reasoning can stay on
     * the device even under cloud orchestration.
     *
     * Same lifecycle contract as [submit] (session row, one in-flight token,
     * Stop/cancelAll honored) but routed through the agent loop instead of the
     * router. The caller MUST run this off the main thread (the brain's
     * `local_answer` handler bridges the suspend GGUF engine with runBlocking)
     * — the chat bridge wraps it in `withContext(Dispatchers.Default)`.
     *
     * Privacy: cloud not ready => the answer comes from the on-device engine and
     * the prompt is never uploaded (the BrainToolAgent LOCAL_ONLY invariant);
     * both down => `LOCAL_DOWN`, not a crash.
     */
    suspend fun submitAgent(
        prompt: String,
        onEvent: (suspend (AgentEvent) -> Unit)? = null,
    ): AgentRuntimeAnswer {
        val clean = prompt.trim()
        require(clean.isNotEmpty()) { "prompt must not be blank" }
        sessionSeq += 1
        val session = InferenceSession(newRequestId(), RoutingMode.HYBRID, now())
        val token = Cancellation()
        synchronized(this) {
            sessions.add(session)
            activeSession = session
            activeToken = token
        }
        taskMonitor.begin(session.requestId, "agent")

        var outcome = "FAILED"
        var provider: String? = null
        try {
            // Pass the FIRST configured cloud provider (whatever its state):
            // BrainToolAgent does the ready-check and the LOCAL_ONLY fallback.
            // With none configured, a not-ready stub makes it fall back to the
            // on-device engine too — the prompt is never uploaded, and both-down
            // is a controlled LOCAL_DOWN, not a crash.
            val cloud: AIProvider = external.firstOrNull() ?: object : AIProvider {
                override val id = "no-cloud"
                override val isLocal = false
                override suspend fun health() = ProviderHealth(false, "no cloud provider configured")
                override suspend fun generate(request: GenerateRequest, cancellation: Cancellation) =
                    throw NoProviderAvailable("agent mode: no cloud provider configured")
            }
            val answer = BrainToolAgent(cloud, local).answer(clean, token, onEvent)
            if (token.cancelled || answer.status == "CANCELLED") throw Cancelled("agent stopped")
            val report = if (answer.status == "DONE")
                taskMonitor.inspect(session.requestId, answer.text, needsEvidence = true) else null
            outcome = if (report?.decision == InspectionDecision.REJECT) "REJECTED" else answer.status
            provider = "agent-${answer.via}"
            return AgentRuntimeAnswer(session, answer, report)
        } catch (e: java.util.concurrent.CancellationException) {
            outcome = "CANCELLED"
            throw e
        } catch (e: Cancelled) {
            outcome = "CANCELLED"
            throw e
        } finally {
            synchronized(this) { clearActiveIf(session) }
            if (token.cancelled && outcome == "DONE") outcome = "CANCELLED"
            taskMonitor.finish(session.requestId, outcome)
            if (session.isRunning) session.finish(now(), outcome, provider)
        }
    }
}

data class AgentRuntimeAnswer(
    val session: InferenceSession,
    val result: BrainToolAnswer,
    val inspection: InspectionResult? = null,
)