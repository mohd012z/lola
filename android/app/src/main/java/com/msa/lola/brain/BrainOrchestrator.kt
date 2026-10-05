package com.msa.lola.brain

interface LocalBrainProvider {
    fun isReady(): Boolean
    fun complete(prompt: String): BrainCandidate
}

/**
 * Coordinates LOLA-owned local reasoning with optional external advice.
 * The local provider remains primary whenever it is available; external output
 * is requested only when the planner selects HYBRID or local inference is not
 * available.
 */
class BrainOrchestrator(
    private val local: LocalBrainProvider,
    private val external: ExternalProvider = UnavailableExternalProvider("external"),
    private val memory: ConversationMemory = ConversationMemory(),
    private val planner: BrainPlanner = BrainPlanner(),
    private val synthesizer: BrainSynthesizer = BrainSynthesizer()
) {
    @Synchronized
    fun answer(prompt: String, localConfidence: Double): BrainSynthesis {
        require(prompt.isNotBlank()) { "prompt must not be blank" }
        require(localConfidence in 0.0..1.0) { "localConfidence must be between 0 and 1" }

        val localReady = local.isReady()
        val externalReady = external.isReady()
        val context = memory.contextFor(prompt)
        val plan = planner.plan(
            BrainRequest(
                prompt = prompt,
                localReady = localReady,
                externalReady = externalReady,
                confidence = localConfidence
            )
        )

        val localCandidate = if (localReady) local.complete(context) else null
        val externalCandidate = if (
            externalReady && (plan.route == BrainRoute.HYBRID || plan.route == BrainRoute.EXTERNAL_FALLBACK)
        ) {
            external.complete(ExternalBrainRequest(prompt = prompt, context = context)).let {
                BrainCandidate(it.text, it.confidence, it.provider)
            }
        } else null

        val result = synthesizer.synthesize(plan.route, localCandidate, externalCandidate)
        memory.remember("user", prompt)
        memory.remember("assistant", result.text)
        return result
    }
}
