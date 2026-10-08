package com.msa.lola.cee

/**
 * P46 — typed active workspace (port of lola_cognitive_blackboard.Blackboard).
 * Operators exchange facts here rather than recursively calling each other.
 */
class Blackboard(val goal: String) {
    val known = LinkedHashMap<String, String>()
    val unknowns = LinkedHashSet<String>()
    val hypotheses = mutableListOf<String>()
    val evidenceIds = LinkedHashSet<String>()
    val contradictions = LinkedHashSet<String>()
    val trace = mutableListOf<String>()

    fun record(event: String) {
        trace.add(event)
    }
}
