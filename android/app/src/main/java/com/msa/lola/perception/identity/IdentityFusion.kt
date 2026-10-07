package com.msa.lola.perception.identity

data class FusionPolicy(
    val acceptIdentity: Float = 0.82f,
    val likelyIdentity: Float = 0.72f,
    val minMargin: Float = 0.05f,
    val maxSpoofRisk: Float = 0.35f,
    val calibrated: Boolean = false,
    val calibrationId: String = "UNVALIDATED",
    val faceModelIds: Set<String> = emptySet(),
    val voiceModelIds: Set<String> = emptySet(),
)

class IdentityFusion(private val policy: FusionPolicy = FusionPolicy()) {
    fun decide(
        candidates: List<IdentityCandidate>,
        evidence: RealityEvidence,
        profile: SecurityProfile,
        faceModelId: String?,
        voiceModelId: String?,
    ): FusionDecision {
        val missing = missingEvidence(profile, evidence, faceModelId, voiceModelId)
        if (missing.isNotEmpty()) {
            return FusionDecision(
                IdentityDecision.SENSOR_FAIL,
                reason = "required evidence unavailable: " + missing.joinToString(","),
            )
        }

        val top = candidates.firstOrNull()
            ?: return FusionDecision(IdentityDecision.UNKNOWN, reason = "no compatible identity candidate")
        val second = candidates.getOrNull(1)
        val margin = top.similarity - (second?.similarity ?: 0f)

        if (evidence.spoofRisk > policy.maxSpoofRisk) {
            return FusionDecision(
                IdentityDecision.SPOOF_SUSPECTED,
                top.subjectId,
                top.similarity,
                margin,
                "spoof-risk veto",
            )
        }
        if (evidence.padAvailable && evidence.padCalibrated && evidence.padScore <= 0f) {
            return FusionDecision(
                IdentityDecision.SPOOF_SUSPECTED,
                top.subjectId,
                top.similarity,
                margin,
                "PAD rejected presentation",
            )
        }
        if (margin < policy.minMargin) {
            return FusionDecision(
                IdentityDecision.UNCERTAIN,
                top.subjectId,
                top.similarity,
                margin,
                "identity confusion margin too small",
            )
        }

        return when {
            top.similarity >= policy.acceptIdentity -> FusionDecision(
                IdentityDecision.VERIFIED,
                top.subjectId,
                top.similarity,
                margin,
                "identity gates passed",
            )
            top.similarity >= policy.likelyIdentity -> FusionDecision(
                IdentityDecision.LIKELY,
                top.subjectId,
                top.similarity,
                margin,
                "likely; collect more evidence",
            )
            else -> FusionDecision(
                IdentityDecision.UNKNOWN,
                identityConfidence = top.similarity,
                margin = margin,
                reason = "candidate below identity threshold",
            )
        }
    }

    private fun missingEvidence(
        profile: SecurityProfile,
        evidence: RealityEvidence,
        faceModelId: String?,
        voiceModelId: String?,
    ): List<String> {
        val missing = mutableListOf<String>()
        if (faceModelId == null) missing += "face"
        if (profile != SecurityProfile.FAST) {
            if (!policy.calibrated) missing += "identity-calibration"
            if (faceModelId != null && policy.faceModelIds.isNotEmpty() && faceModelId !in policy.faceModelIds) {
                missing += "face-calibration-model-mismatch"
            }
            if (!evidence.padAvailable) missing += "anti-spoof"
            else if (!evidence.padCalibrated) missing += "anti-spoof-calibration"
        }
        if (profile == SecurityProfile.SECURE || profile == SecurityProfile.MAX_SECURITY) {
            if (voiceModelId == null) missing += "voice"
            if (voiceModelId != null && policy.voiceModelIds.isNotEmpty() && voiceModelId !in policy.voiceModelIds) {
                missing += "voice-calibration-model-mismatch"
            }
            if (!evidence.thermalCalibrated || evidence.thermalConsistency <= 0f) missing += "thermal"
            if (evidence.sensorSyncQuality <= 0f) missing += "sensor-sync"
        }
        if (profile == SecurityProfile.MAX_SECURITY) {
            if (!evidence.depthCalibrated || evidence.depthConsistency <= 0f) missing += "depth"
        }
        return missing.distinct()
    }
}
