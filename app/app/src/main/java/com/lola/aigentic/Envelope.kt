package com.lola.aigentic

/**
 * Capability envelope — one kernel, three runtimes (Android edition).
 *
 * Kotlin port of lola_capability_envelope.py with the SAME constants and the
 * SAME derivation rules, so the portable Android runtime and the Python
 * kernel agree: the envelope = what the runtime registers (imported GGUF
 * models, network, human, budget). Protocol / memory / evidence invariants
 * are identical — "same kernel" is checkable, not asserted.
 *
 *   - portable  (Android):  offline floor; L5/L6 appear only when a GGUF is
 *                           imported; L7 only with network.
 *   - universal (Web):      full protocol surface over network.
 *   - heavy     (Desktop):  everything + largest budget.
 */
object Envelope {
    const val PROTOCOL_VERSION = "lola-kernel/v1"
    const val MEMORY_MODEL = "lks/v1"
    val EVIDENCE_CLASSES = listOf("E0", "E1", "E2", "E3", "E4", "E5", "E6")

    const val RUNTIME_ANDROID = "android"
    const val RUNTIME_WEB = "web"
    const val RUNTIME_DESKTOP = "desktop"

    const val TINY_PARAM_CUTOFF = 2_000_000_000L
    const val TINY_COST_RANK = 1
    const val LARGE_COST_RANK = 2
    const val REMOTE_COST_RANK = 3

    const val BASE_BUDGET_ANDROID = 4096
    const val BASE_BUDGET_WEB = 8192
    const val BASE_BUDGET_DESKTOP = 65536

    data class ModelTier(
        val name: String,
        val ladderLevel: String,
        val costRank: Int,
        val adapterName: String = "unbound"
    )

    data class Envelope(
        val runtime: String,
        val reachableLevels: List<String>,
        val tiers: List<ModelTier>,
        val excluded: List<String>,
        val reasons: List<String>,
        val hasNetwork: Boolean,
        val humanAvailable: Boolean,
        val budgetTokens: Int,
        val localModelCount: Int,
        val activeModel: String? = null,
        val protocol: String = PROTOCOL_VERSION,
        val memoryModel: String = MEMORY_MODEL,
        val evidenceClasses: List<String> = EVIDENCE_CLASSES
    ) {
        val tierNames: List<String> get() = tiers.map { it.name }

        fun toJson(): String {
            fun arr(items: List<String>) = items.joinToString(",") { "\"" + it.replace("\"", "\\\"") + "\"" }
            return buildString {
                append("{")
                append("\"runtime\":") .append('"').append(runtime).append('"')
                append(",\"reachable_levels\":[").append(arr(reachableLevels)).append("]")
                append(",\"tier_names\":[").append(arr(tierNames)).append("]")
                append(",\"excluded\":[").append(arr(excluded)).append("]")
                append(",\"reasons\":[").append(arr(reasons)).append("]")
                append(",\"has_network\":").append(hasNetwork)
                append(",\"human_available\":").append(humanAvailable)
                append(",\"budget_tokens\":").append(budgetTokens)
                append(",\"local_model_count\":").append(localModelCount)
            append(",\"active_model\":").append(activeModel?.let { "\"$it\"" } ?: "null")
                append(",\"protocol\":\"").append(protocol).append('"')
                append(",\"memory_model\":\"").append(memoryModel).append('"')
                append(",\"evidence_classes\":[").append(arr(evidenceClasses)).append("]")
                append("}")
            }
        }
    }

    /**
     * [models] is model id -> total params (null when the header had no dims;
     * such models are treated as the small rung — the conservative choice).
     * [activeModelId] selects WHICH imported model the local rungs bind to
     * (the user's explicit activation). Null = fall back to "any imported"
     * (documented in reasons as fallback binding).
     */
    fun build(
        runtime: String,
        models: Map<String, Long?> = emptyMap(),
        hasNetwork: Boolean = runtime != RUNTIME_ANDROID,
        humanAvailable: Boolean = true,
        activeModelId: String? = null,
        budgetTokens: Int = when (runtime) {
            RUNTIME_WEB -> BASE_BUDGET_WEB
            RUNTIME_DESKTOP -> BASE_BUDGET_DESKTOP
            else -> BASE_BUDGET_ANDROID
        },
        runtimeStrict: Boolean = false,
        externalEligible: Boolean = hasNetwork,
        internalExecutors: Set<String> = emptySet()
    ): Envelope {
        val tiers = mutableListOf<ModelTier>()
        val excluded = mutableSetOf<String>()
        val reasons = mutableListOf<String>()

        val scoped: Map<String, Long?> =
            if (activeModelId != null && models.containsKey(activeModelId))
                mapOf(activeModelId to models[activeModelId])
            else if (runtimeStrict) emptyMap() else models

        if (activeModelId != null && models.containsKey(activeModelId)) {
            reasons += "binding: active model $activeModelId"
        } else if (models.isNotEmpty()) {
            reasons += "binding: fallback (no active model set; any imported counts)"
        }

        val small = scoped.filter { it.value == null || it.value!! < TINY_PARAM_CUTOFF }.keys
        val large = scoped.filter { it.value != null && it.value!! >= TINY_PARAM_CUTOFF }.keys

        if (small.isNotEmpty() || large.isNotEmpty()) {
            if (small.isNotEmpty()) {
                tiers += ModelTier("tiny_local", "L5", TINY_COST_RANK, "gguf:" + small.first())
                reasons += "L5 available: ${small.size} small GGUF imported"
            } else {
                excluded += "L5"
                reasons += "L5 excluded: no small (<2B) GGUF imported"
            }
            if (large.isNotEmpty()) {
                tiers += ModelTier("large_local", "L6", LARGE_COST_RANK, "gguf:" + large.first())
                reasons += "L6 available: ${large.size} large (>=2B) GGUF imported"
            } else {
                excluded += "L6"
                reasons += "L6 excluded: no large (>=2B) GGUF imported"
            }
        } else {
            excluded += "L5"; excluded += "L6"
            reasons += "L5/L6 excluded: no GGUF imported into this runtime's store"
        }

        if (hasNetwork && externalEligible) {
            tiers += ModelTier("remote_optional", "L7", REMOTE_COST_RANK, "remote")
            reasons += "L7 available: network present"
        } else {
            excluded += "L7"
            reasons += if (hasNetwork) "L7 excluded: no eligible external route" else "L7 excluded: no network"
        }

        if (!humanAvailable) {
            excluded += "L8"
            reasons += "L8 excluded: human escalation disabled"
        }

        if (runtimeStrict) excluded.addAll(listOf("L1","L2","L3","L4").filter { it !in internalExecutors })
        if (runtimeStrict) reasons += "L1-L4: only registered bounded executors; not full governed kernel"
        val order = listOf("L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8")
        val reachable = order.filter { lvl ->
            when (lvl) {
                "L5", "L6", "L7" -> tiers.any { it.ladderLevel == lvl }
                "L8" -> humanAvailable
                "L1", "L2", "L3", "L4" -> !runtimeStrict || lvl in internalExecutors
                else -> true
            }
        }

        return Envelope(
            runtime = runtime,
            reachableLevels = reachable,
            tiers = tiers,
            excluded = excluded.toList(),
            reasons = reasons,
            hasNetwork = hasNetwork,
            humanAvailable = humanAvailable,
            budgetTokens = budgetTokens,
            localModelCount = models.size,
            activeModel = activeModelId?.takeIf { models.containsKey(it) }
        )
    }
}
