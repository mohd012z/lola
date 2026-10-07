package com.msa.lola.perception.identity

data class ModelLicensePolicy(val allowCommercial: Boolean = false) {
    fun allows(descriptor: ModelDescriptor): Boolean = when (descriptor.licenseClass) {
        ModelLicenseClass.INTERNAL, ModelLicenseClass.PERMISSIVE -> true
        ModelLicenseClass.COMMERCIAL -> allowCommercial
        ModelLicenseClass.UNSPECIFIED -> false
    }
}

class HybridFaceEncoder(
    private val mode: BiometricBackendMode = BiometricBackendMode.HYBRID_AUTO,
    private val internal: FaceEncoder = InternalFaceEncoder(),
    private val preferred: FaceEncoder? = null,
    private val licensePolicy: ModelLicensePolicy = ModelLicensePolicy(),
) : FaceEncoder {
    override val descriptor: ModelDescriptor
        get() = when (mode) {
            BiometricBackendMode.INTERNAL_ONLY -> internal.descriptor
            BiometricBackendMode.MODEL_ONLY -> preferred?.descriptor ?: ModelDescriptor(
                "missing-face-model", "0", ModelLicenseClass.UNSPECIFIED, "NONE"
            )
            BiometricBackendMode.HYBRID_AUTO -> ModelDescriptor(
                "lola-hybrid-face", "1", ModelLicenseClass.INTERNAL, "LOLA-INTERNAL"
            )
        }

    override fun encode(sample: FaceSample): Embedding? = when (mode) {
        BiometricBackendMode.INTERNAL_ONLY -> internal.encode(sample)
        BiometricBackendMode.MODEL_ONLY -> preferred
            ?.takeIf { licensePolicy.allows(it.descriptor) }
            ?.encode(sample)
        BiometricBackendMode.HYBRID_AUTO -> preferred
            ?.takeIf { licensePolicy.allows(it.descriptor) }
            ?.encode(sample)
            ?: internal.encode(sample)
    }
}

class HybridVoiceEncoder(
    private val mode: BiometricBackendMode = BiometricBackendMode.HYBRID_AUTO,
    private val internal: VoiceEncoder = InternalVoiceEncoder(),
    private val preferred: VoiceEncoder? = null,
    private val licensePolicy: ModelLicensePolicy = ModelLicensePolicy(),
) : VoiceEncoder {
    override val descriptor: ModelDescriptor
        get() = when (mode) {
            BiometricBackendMode.INTERNAL_ONLY -> internal.descriptor
            BiometricBackendMode.MODEL_ONLY -> preferred?.descriptor ?: ModelDescriptor(
                "missing-voice-model", "0", ModelLicenseClass.UNSPECIFIED, "NONE"
            )
            BiometricBackendMode.HYBRID_AUTO -> ModelDescriptor(
                "lola-hybrid-voice", "1", ModelLicenseClass.INTERNAL, "LOLA-INTERNAL"
            )
        }

    override fun encode(sample: AudioSample): Embedding? = when (mode) {
        BiometricBackendMode.INTERNAL_ONLY -> internal.encode(sample)
        BiometricBackendMode.MODEL_ONLY -> preferred
            ?.takeIf { licensePolicy.allows(it.descriptor) }
            ?.encode(sample)
        BiometricBackendMode.HYBRID_AUTO -> preferred
            ?.takeIf { licensePolicy.allows(it.descriptor) }
            ?.encode(sample)
            ?: internal.encode(sample)
    }
}
