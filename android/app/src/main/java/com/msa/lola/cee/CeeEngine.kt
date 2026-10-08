package com.msa.lola.cee

import com.msa.lola.engine.AIProvider
import com.msa.lola.engine.Cancellation
import com.msa.lola.engine.GenerateRequest
import com.msa.lola.engine.GenerateResult
import com.msa.lola.engine.LocalEngine
import com.msa.lola.engine.ProviderHealth

/**
 * P46 — the CEE as a deterministic local engine (thread P19F).
 *
 * Bridges the ported CEE core into the `LocalEngine` contract so the controller
 * can treat it as a first-tier local: it is READY iff the store is non-empty, and
 * it answers a prompt ONLY when the prompt maps to validated store content
 * (`isApplicable`). A prompt it cannot answer is NOT an error the router must
 * swallow — the controller probes applicability first and simply does not route
 * through it, so an inapplicable prompt falls through to GGUF/cloud unchanged.
 *
 * The answer is a DETERMINISTIC, evidence-cited summary of the matched entity's
 * validated neighborhood (lookup + graph-expand + a rule) — no neural inference,
 * no network, reproducible byte-for-byte from the store. It is marked
 * `DETERMINISTIC` (not `UNVERIFIED`) because it is read straight from validated
 * knowledge, and `needsRecheck = false`.
 */
class CeeEngine(
    val store: CognitiveStore,
) : LocalEngine {
    override val id = "local-cee"
    override val isLocal = true

    /** Honest: the CEE is ready only when it actually has knowledge to answer with. */
    override suspend fun health(): ProviderHealth = when {
        store.isEmpty -> ProviderHealth(false, "CEE store empty (no validated knowledge)")
        else -> ProviderHealth(true, "CEE ready (${store.relationCount} relations, ${store.entityCount} entities)")
    }

    override suspend fun loadModel(path: String): ProviderHealth =
        health() // the CEE has no heavyweight model to load; readiness = a non-empty store

    override suspend fun unload() {
        // no-op: the CEE holds no resident model (the store is injected by the caller)
    }

    /**
     * Deterministic applicability: the prompt names an entity in the store (the
     * entity id appears verbatim, case-insensitive), OR it contains both words of
     * a two-word entity function. Fail-closed: an empty store never matches.
     */
    fun matchEntity(prompt: String): String? {
        if (store.isEmpty) return null
        val p = prompt.lowercase().trim()
        if (p.length < 3) return null
        for (e in store.entities().values) {
            val eid = e.id.lowercase()
            if (eid.length >= 3 && p.contains(eid)) return e.id
            val words = e.function.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }
            if (words.size >= 2 && words.all { p.contains(it) }) return e.id
        }
        return null
    }

    fun isApplicable(prompt: String): Boolean = matchEntity(prompt) != null

    /**
     * Deterministic abnormal observations: neighbors the prompt itself names are
     * treated as "observed abnormal" (the user reports them). This is the only
     * input to the causal trace, so the answer is fully determined by (store,
     * prompt) — no model, no randomness.
     */
    private fun observedAbnormal(entity: String, prompt: String): Map<String, Boolean> {
        val p = prompt.lowercase()
        val out = LinkedHashMap<String, Boolean>()
        for (n in CeeOperators.graphExpand(store, entity)) {
            if (n.lowercase().length >= 3 && p.contains(n.lowercase())) out[n] = true
        }
        return out
    }

    override suspend fun generate(request: GenerateRequest, cancellation: Cancellation): GenerateResult {
        val entity = matchEntity(request.prompt)
            ?: throw CeeNotApplicable(request.prompt)
        if (cancellation.cancelled) throw com.msa.lola.engine.Cancelled("generation cancelled")
        val board = Blackboard(goal = request.prompt)
        val lookup = CeeOperators.lookup(store, entity)
        val neighbors = CeeOperators.graphExpand(store, entity)
        val evidence = lookup.map { it.evidenceId }.distinct().sorted()
        // The only input to the causal trace: neighbors the prompt itself names
        // are treated as observed abnormal (the user reports them).
        val root = CeeOperators.causalTraceUpstream(store, entity, abnormal = observedAbnormal(entity, request.prompt))
        CeeOperators.ruleExecute(
            condition = lookup.isNotEmpty(),
            conclusion = "entity_resolved:$entity",
            board = board,
            evidenceIds = evidence,
        )
        val e = store.entities()[entity]
        val text = buildString {
            append("CEE: ").append(entity)
            if (e != null) append(" [").append(e.kind).append("] ").append(e.function)
            if (neighbors.isNotEmpty()) append(" | related: ").append(neighbors.joinToString(", "))
            if (evidence.isNotEmpty()) append(" | evidence: ").append(evidence.joinToString(", "))
            if (root.status == "ROOT_CAUSE") append(" | root-cause: ").append(root.rootCause)
            append(" | deterministic (no model inference)")
        }
        return GenerateResult(
            text = text,
            provider = id,
            local = true,
            evidenceState = "DETERMINISTIC",
            provenance = if (evidence.isNotEmpty()) evidence else listOf(entity),
            needsRecheck = false,
        )
    }
}

/** A prompt the CEE cannot answer — the controller falls through to the router. */
class CeeNotApplicable(val prompt: String) :
    RuntimeException("CEE not applicable: no entity matches the prompt")
