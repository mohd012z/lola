package com.msa.lola.perception.identity

/**
 * Local-first biometric memory and decision engine.
 *
 * Enrollment is explicit. Verification never auto-enrolls or mutates canonical templates.
 */
class IdentityPerceptionEngine(
    private val faceEncoder: FaceEncoder = HybridFaceEncoder(),
    private val voiceEncoder: VoiceEncoder = HybridVoiceEncoder(),
    private val fusion: IdentityFusion = IdentityFusion(),
) {
    private data class Prototype(val subjectId: String, val modality: String, val embedding: Embedding)
    private val prototypes = mutableListOf<Prototype>()

    @Synchronized
    fun enrollFace(subjectId: String, sample: FaceSample): Boolean {
        require(subjectId.isNotBlank()) { "subjectId must not be blank" }
        val embedding = faceEncoder.encode(sample) ?: return false
        prototypes.removeAll {
            it.subjectId == subjectId && it.modality == "face" && it.embedding.modelId == embedding.modelId
        }
        prototypes += Prototype(subjectId, "face", embedding)
        return true
    }

    @Synchronized
    fun enrollVoice(subjectId: String, sample: AudioSample): Boolean {
        require(subjectId.isNotBlank()) { "subjectId must not be blank" }
        val embedding = voiceEncoder.encode(sample) ?: return false
        prototypes.removeAll {
            it.subjectId == subjectId && it.modality == "voice" && it.embedding.modelId == embedding.modelId
        }
        prototypes += Prototype(subjectId, "voice", embedding)
        return true
    }

    @Synchronized
    fun removeSubject(subjectId: String) {
        prototypes.removeAll { it.subjectId == subjectId }
    }

    @Synchronized
    fun verify(
        face: FaceSample?,
        voice: AudioSample? = null,
        evidence: RealityEvidence = RealityEvidence(),
        profile: SecurityProfile = SecurityProfile.FAST,
        topK: Int = 5,
    ): FusionDecision {
        val faceEmbedding = face?.let(faceEncoder::encode)
        val voiceEmbedding = voice?.let(voiceEncoder::encode)
        val scores = linkedMapOf<String, MutableList<Pair<String, Float>>>()

        if (faceEmbedding != null) collect("face", faceEmbedding, scores)
        if (voiceEmbedding != null) collect("voice", voiceEmbedding, scores)

        val candidates = scores.map { (subjectId, entries) ->
            val byModality = entries.groupBy({ it.first }, { it.second })
            val modalityBest = byModality.mapValues { (_, values) -> values.maxOrNull() ?: 0f }
            IdentityCandidate(
                subjectId = subjectId,
                similarity = modalityBest.values.average().toFloat(),
                modalities = modalityBest.keys,
            )
        }.sortedByDescending { it.similarity }.take(topK)

        return fusion.decide(
            candidates = candidates,
            evidence = evidence,
            profile = profile,
            faceModelId = faceEmbedding?.modelId,
            voiceModelId = voiceEmbedding?.modelId,
        )
    }

    private fun collect(
        modality: String,
        query: Embedding,
        scores: MutableMap<String, MutableList<Pair<String, Float>>>,
    ) {
        prototypes.asSequence()
            .filter { it.modality == modality && VectorMath.compatible(query, it.embedding) }
            .forEach { prototype ->
                val similarity = VectorMath.cosine(query.values, prototype.embedding.values)
                scores.getOrPut(prototype.subjectId) { mutableListOf() } += modality to similarity
            }
    }
}
