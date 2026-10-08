package com.msa.lola.cee

/**
 * P46 — the five deterministic CEE operators (1:1 port of lola_cee v0.1).
 * Each is pure and reproducible; the causal tracer fails closed (UNKNOWN /
 * AMBIGUOUS / CYCLE / DEPTH_LIMIT) rather than guessing on an ambiguous or
 * cyclic graph — the P17 "no guess" invariant.
 */
object CeeOperators {

    data class CausalResult(
        val rootCause: String?,
        val chain: List<String>,
        val evidenceIds: List<String>,
        val status: String,
    )

    /** All validated knowledge edges out of [entityId]. */
    fun lookup(store: CognitiveStore, entityId: String): List<Relation> =
        store.outgoing(entityId)

    /** The 1-hop neighborhood (out + in), sorted for determinism. */
    fun graphExpand(store: CognitiveStore, entityId: String): List<String> {
        val nodes = LinkedHashSet<String>()
        nodes.addAll(store.outgoing(entityId).map { it.target })
        nodes.addAll(store.incoming(entityId).map { it.source })
        return nodes.sorted()
    }

    /**
     * Fire a rule: when [condition] holds, record [conclusion] as a hypothesis
     * (idempotent), fold in [evidenceIds], and trace it. Returns whether it fired.
     */
    fun ruleExecute(
        condition: Boolean,
        conclusion: String,
        board: Blackboard,
        evidenceIds: Collection<String> = emptyList(),
    ): Boolean {
        if (!condition) return false
        if (conclusion !in board.hypotheses) board.hypotheses.add(conclusion)
        board.evidenceIds.addAll(evidenceIds)
        board.record("RULE:" + conclusion)
        return true
    }

    /** Deterministically drop [rejected] from [candidates]. */
    fun constraintFilter(candidates: Collection<String>, rejected: Collection<String>): List<String> {
        val deny = rejected.toSet()
        return candidates.map { it }.toSet().filter { it !in deny }.sorted()
    }

    /**
     * Trace DEPENDS_ON edges upstream from [failedEntity]; return the first
     * dependency observed as [abnormal]. Fails closed: UNKNOWN (no dependency),
     * AMBIGUOUS (more than one VALIDATED dependency at a node — v0.1 does not
     * guess), CYCLE (revisit), DEPTH_LIMIT (exceeded [maxDepth]).
     */
    fun causalTraceUpstream(
        store: CognitiveStore,
        failedEntity: String,
        abnormal: Map<String, Boolean>,
        maxDepth: Int = 32,
    ): CausalResult {
        val chain = mutableListOf(failedEntity)
        val evidence = mutableListOf<String>()
        val seen = LinkedHashSet<String>()
        seen.add(failedEntity)
        var current = failedEntity
        repeat(maxDepth) {
            val deps = store.outgoing(current, "DEPENDS_ON").filter { it.state == "VALIDATED" }
            if (deps.isEmpty()) {
                return CausalResult(null, chain.toList(), evidence.distinct().sorted(), "UNKNOWN")
            }
            if (deps.size != 1) {
                return CausalResult(null, chain.toList(), evidence.distinct().sorted(), "AMBIGUOUS")
            }
            val rel = deps.first()
            evidence.add(rel.evidenceId)
            current = rel.target
            if (current in seen) {
                return CausalResult(null, chain.toList(), evidence.distinct().sorted(), "CYCLE")
            }
            seen.add(current)
            chain.add(current)
            if (abnormal[current] == true) {
                return CausalResult(current, chain.toList(), evidence.distinct().sorted(), "ROOT_CAUSE")
            }
        }
        return CausalResult(null, chain.toList(), evidence.distinct().sorted(), "DEPTH_LIMIT")
    }
}
