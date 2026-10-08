package com.msa.lola.cee

/**
 * P46 — the CEE / LCF Runtime port (thread P19F, architecture §"CEE → GGUF →
 * cloud only if all local unavailable").
 *
 * A 1:1 Kotlin port of the deterministic P17 CEE core (lola_cognitive_store /
 * lola_cognitive_blackboard / lola_cee). Pure JVM: no Android, no AI, no network.
 * The CEE answers a prompt only when it maps to validated store content — it is
 * the deterministic third local tier, fail-closed when the store is empty or a
 * prompt is not applicable (never a fabricated answer).
 */

/** A validated logical-knowledge edge. Mirrors lola_cognitive_store.Relation. */
data class Relation(
    val source: String,
    val predicate: String,
    val target: String,
    val evidenceId: String,
    val state: String = "VALIDATED",
) {
    companion object {
        val STATES = setOf("VALIDATED", "CONDITIONAL", "DISPUTED", "FALSIFIED", "STALE", "SUPERSEDED")
    }
}

/**
 * In-memory logical-knowledge store. Mirrors lola_cognitive_store.CognitiveStore
 * (the SQLite prototype's semantics, minus the SQL). Deterministic ordering so
 * results are reproducible and diffable (the P17 invariant).
 */
class CognitiveStore {
    private val entities = LinkedHashMap<String, Entity>()
    private val relations = LinkedHashSet<Relation>()
    private val outgoing = HashMap<String, MutableList<Relation>>()
    private val incoming = HashMap<String, MutableList<Relation>>()

    data class Entity(val id: String, val kind: String, val function: String = "")

    /** Read-only view of the entities (for the applicability matcher). */
    fun entities(): Map<String, Entity> = entities.toMap()

    fun addEntity(entityId: String, kind: String, function: String = "") {
        entities[entityId] = Entity(entityId, kind, function)
    }

    fun addRelation(relation: Relation) {
        require(relation.state in Relation.STATES) { "invalid relation state: ${relation.state}" }
        if (relations.add(relation)) {
            outgoing.getOrPut(relation.source) { mutableListOf() }.add(relation)
            incoming.getOrPut(relation.target) { mutableListOf() }.add(relation)
        }
    }

    /** All edges from [source] (optionally one predicate), sorted for determinism. */
    fun outgoing(source: String, predicate: String? = null): List<Relation> =
        (outgoing[source].orEmpty().filter { predicate == null || it.predicate == predicate })
            .sortedWith(compareBy({ it.predicate }, { it.target }, { it.evidenceId }))

    /** All edges to [target] (optionally one predicate), sorted for determinism. */
    fun incoming(target: String, predicate: String? = null): List<Relation> =
        (incoming[target].orEmpty().filter { predicate == null || it.predicate == predicate })
            .sortedWith(compareBy({ it.source }, { it.predicate }, { it.evidenceId }))

    val entityCount: Int get() = entities.size
    val relationCount: Int get() = relations.size
    val isEmpty: Boolean get() = relations.isEmpty()
    val isNotEmpty: Boolean get() = relations.isNotEmpty()
}
