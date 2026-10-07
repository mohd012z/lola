package com.msa.lola.perception.identity

enum class BiometricBackendMode { HYBRID_AUTO, INTERNAL_ONLY, MODEL_ONLY }
enum class ModelLicenseClass { INTERNAL, PERMISSIVE, COMMERCIAL, UNSPECIFIED }
enum class SecurityProfile { FAST, BALANCED, SECURE, MAX_SECURITY }
enum class IdentityDecision { VERIFIED, LIKELY, UNCERTAIN, UNKNOWN, SPOOF_SUSPECTED, SENSOR_FAIL }

data class FaceSample(
    val width: Int,
    val height: Int,
    /** Interleaved RGB888. */
    val rgb: ByteArray,
) {
    init {
        require(width > 0 && height > 0) { "face dimensions must be positive" }
        require(rgb.size == width * height * 3) { "rgb length does not match dimensions" }
    }
}

data class AudioSample(
    val sampleRate: Int,
    val pcm16: ShortArray,
) {
    init { require(sampleRate > 0) { "sampleRate must be positive" } }
}

data class Embedding(
    val modelId: String,
    val modelVersion: String,
    val values: FloatArray,
    val normalized: Boolean = true,
)

data class IdentityCandidate(
    val subjectId: String,
    val similarity: Float,
    val modalities: Set<String>,
)

data class RealityEvidence(
    val motionConsistency: Float = 0f,
    val avSync: Float = 0f,
    val thermalConsistency: Float = 0f,
    val depthConsistency: Float = 0f,
    val spoofRisk: Float = 0f,
    val padScore: Float = 0f,
    val padAvailable: Boolean = false,
    val padCalibrated: Boolean = false,
    val thermalCalibrated: Boolean = false,
    val depthCalibrated: Boolean = false,
    val sensorSyncQuality: Float = 0f,
)

data class FusionDecision(
    val decision: IdentityDecision,
    val subjectId: String? = null,
    val identityConfidence: Float = 0f,
    val margin: Float = 0f,
    val reason: String,
)

data class ModelDescriptor(
    val modelId: String,
    val modelVersion: String,
    val licenseClass: ModelLicenseClass,
    val licenseId: String,
)

interface FaceEncoder {
    val descriptor: ModelDescriptor
    fun encode(sample: FaceSample): Embedding?
}

interface VoiceEncoder {
    val descriptor: ModelDescriptor
    fun encode(sample: AudioSample): Embedding?
}
