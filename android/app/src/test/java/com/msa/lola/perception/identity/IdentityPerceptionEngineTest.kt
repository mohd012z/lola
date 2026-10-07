package com.msa.lola.perception.identity

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class IdentityPerceptionEngineTest {
    private fun face(seed: Int): FaceSample {
        val w = 32
        val h = 32
        val rgb = ByteArray(w * h * 3)
        var p = 0
        for (y in 0 until h) for (x in 0 until w) {
            val base = ((x * (seed + 3) + y * (seed + 7) + ((x * y + seed) % 17) * 9) and 0xff)
            rgb[p++] = base.toByte()
            rgb[p++] = ((base * 3 + seed * 11) and 0xff).toByte()
            rgb[p++] = ((255 - base + seed * 5) and 0xff).toByte()
        }
        return FaceSample(w, h, rgb)
    }

    private fun voice(hz: Double, sampleRate: Int = 16_000): AudioSample {
        val pcm = ShortArray(sampleRate)
        for (i in pcm.indices) {
            val t = i.toDouble() / sampleRate
            pcm[i] = (sin(2.0 * PI * hz * t) * 14_000.0).toInt().toShort()
        }
        return AudioSample(sampleRate, pcm)
    }

    @Test fun builtInFaceDescriptorIsStableAndWeightFree() {
        val encoder = InternalFaceEncoder()
        val a = encoder.encode(face(1))!!
        val b = encoder.encode(face(1))!!
        assertEquals(128, a.values.size)
        assertEquals(ModelLicenseClass.INTERNAL, encoder.descriptor.licenseClass)
        assertTrue(VectorMath.cosine(a.values, b.values) > 0.999f)
    }

    @Test fun builtInVoiceDescriptorIsStableAndWeightFree() {
        val encoder = InternalVoiceEncoder()
        val a = encoder.encode(voice(220.0))!!
        val b = encoder.encode(voice(220.0))!!
        assertEquals(64, a.values.size)
        assertEquals(ModelLicenseClass.INTERNAL, encoder.descriptor.licenseClass)
        assertTrue(VectorMath.cosine(a.values, b.values) > 0.999f)
    }

    @Test fun hybridAutoFallsBackWhenPreferredModelIsUnavailable() {
        val unavailable = object : FaceEncoder {
            override val descriptor = ModelDescriptor("open-face", "1", ModelLicenseClass.PERMISSIVE, "Apache-2.0")
            override fun encode(sample: FaceSample): Embedding? = null
        }
        val encoder = HybridFaceEncoder(preferred = unavailable)
        val result = encoder.encode(face(3))
        assertNotNull(result)
        assertEquals("lola-builtin-face-gridgrad-v1", result!!.modelId)
    }

    @Test fun commercialModelRequiresExplicitOptIn() {
        val commercial = object : FaceEncoder {
            override val descriptor = ModelDescriptor("paid-face", "1", ModelLicenseClass.COMMERCIAL, "VENDOR")
            override fun encode(sample: FaceSample) = Embedding("paid-face", "1", FloatArray(4) { 0.5f })
        }
        val blocked = HybridFaceEncoder(
            mode = BiometricBackendMode.MODEL_ONLY,
            preferred = commercial,
            licensePolicy = ModelLicensePolicy(allowCommercial = false),
        )
        assertNull(blocked.encode(face(2)))

        val allowed = HybridFaceEncoder(
            mode = BiometricBackendMode.MODEL_ONLY,
            preferred = commercial,
            licensePolicy = ModelLicensePolicy(allowCommercial = true),
        )
        assertNotNull(allowed.encode(face(2)))
    }

    @Test fun fastProfileCanVerifyEnrolledInternalFace() {
        val engine = IdentityPerceptionEngine()
        assertTrue(engine.enrollFace("alice", face(5)))
        val decision = engine.verify(face(5), profile = SecurityProfile.FAST)
        assertEquals(IdentityDecision.VERIFIED, decision.decision)
        assertEquals("alice", decision.subjectId)
    }

    @Test fun balancedProfileFailsClosedWithoutCalibratedPad() {
        val engine = IdentityPerceptionEngine()
        assertTrue(engine.enrollFace("alice", face(5)))
        val decision = engine.verify(face(5), profile = SecurityProfile.BALANCED)
        assertEquals(IdentityDecision.SENSOR_FAIL, decision.decision)
        assertTrue(decision.reason.contains("anti-spoof"))
    }

    @Test fun spoofRiskVetoesExcellentIdentityMatch() {
        val fusion = IdentityFusion(FusionPolicy(calibrated = true, faceModelIds = setOf("face")))
        val decision = fusion.decide(
            candidates = listOf(IdentityCandidate("alice", 0.99f, setOf("face"))),
            evidence = RealityEvidence(
                spoofRisk = 0.95f,
                padScore = 0.9f,
                padAvailable = true,
                padCalibrated = true,
            ),
            profile = SecurityProfile.BALANCED,
            faceModelId = "face",
            voiceModelId = null,
        )
        assertEquals(IdentityDecision.SPOOF_SUSPECTED, decision.decision)
    }

    @Test fun identicalCandidatesRemainUncertainInsteadOfGuessing() {
        val engine = IdentityPerceptionEngine()
        val sample = face(9)
        assertTrue(engine.enrollFace("twin-a", sample))
        assertTrue(engine.enrollFace("twin-b", sample))
        val decision = engine.verify(sample, profile = SecurityProfile.FAST)
        assertEquals(IdentityDecision.UNCERTAIN, decision.decision)
    }
}
