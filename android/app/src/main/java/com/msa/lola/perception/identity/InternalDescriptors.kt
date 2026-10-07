package com.msa.lola.perception.identity

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Weight-free face descriptor owned by LOLA.
 *
 * This is deliberately a lower-assurance fallback for offline recognition,
 * candidate narrowing and bootstrapping. It is not a substitute for a
 * deployment-calibrated learned biometric encoder in high-security profiles.
 */
class InternalFaceEncoder : FaceEncoder {
    override val descriptor = ModelDescriptor(
        modelId = "lola-builtin-face-gridgrad-v1",
        modelVersion = "1",
        licenseClass = ModelLicenseClass.INTERNAL,
        licenseId = "LOLA-INTERNAL",
    )

    override fun encode(sample: FaceSample): Embedding? {
        if (sample.width < 24 || sample.height < 24) return null
        val gray = FloatArray(sample.width * sample.height)
        var src = 0
        for (i in gray.indices) {
            val r = sample.rgb[src++].toInt() and 0xff
            val g = sample.rgb[src++].toInt() and 0xff
            val b = sample.rgb[src++].toInt() and 0xff
            gray[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }

        val mean = gray.average().toFloat()
        var variance = 0f
        for (v in gray) {
            val d = v - mean
            variance += d * d
        }
        val std = sqrt(variance / max(1, gray.size)).coerceAtLeast(1e-4f)
        for (i in gray.indices) gray[i] = ((gray[i] - mean) / std).coerceIn(-3f, 3f)

        val out = FloatArray(128)
        fillBlocks(gray, sample.width, sample.height, out, 0, gradient = false)
        fillBlocks(gray, sample.width, sample.height, out, 64, gradient = true)
        VectorMath.l2NormalizeInPlace(out)
        return Embedding(descriptor.modelId, descriptor.modelVersion, out)
    }

    private fun fillBlocks(
        gray: FloatArray,
        width: Int,
        height: Int,
        out: FloatArray,
        offset: Int,
        gradient: Boolean,
    ) {
        for (by in 0 until 8) {
            val y0 = by * height / 8
            val y1 = ((by + 1) * height / 8).coerceAtMost(height)
            for (bx in 0 until 8) {
                val x0 = bx * width / 8
                val x1 = ((bx + 1) * width / 8).coerceAtMost(width)
                var sum = 0f
                var count = 0
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val value = if (!gradient) {
                            gray[y * width + x]
                        } else if (x == 0 || y == 0 || x >= width - 1 || y >= height - 1) {
                            0f
                        } else {
                            val dx = gray[y * width + x + 1] - gray[y * width + x - 1]
                            val dy = gray[(y + 1) * width + x] - gray[(y - 1) * width + x]
                            sqrt(dx * dx + dy * dy)
                        }
                        sum += value
                        count++
                    }
                }
                out[offset + by * 8 + bx] = if (count == 0) 0f else sum / count
            }
        }
    }
}

/** Weight-free DSP speaker descriptor for offline fallback/candidate narrowing. */
class InternalVoiceEncoder : VoiceEncoder {
    override val descriptor = ModelDescriptor(
        modelId = "lola-builtin-voice-dsp-v1",
        modelVersion = "1",
        licenseClass = ModelLicenseClass.INTERNAL,
        licenseId = "LOLA-INTERNAL",
    )

    override fun encode(sample: AudioSample): Embedding? {
        if (sample.sampleRate < 8_000 || sample.pcm16.size < sample.sampleRate / 2) return null
        val mono = normalize(sample.pcm16)
        val out = FloatArray(64)

        val maxHz = (sample.sampleRate / 2f * 0.92f).coerceAtMost(7_600f)
        val minHz = 120f
        for (i in 0 until 32) {
            val t = i / 31f
            val hz = minHz * exp(ln(maxHz / minHz) * t)
            out[i] = ln(1f + goertzelPower(mono, sample.sampleRate, hz))
        }

        for (i in 0 until 16) {
            val a = i * mono.size / 16
            val b = ((i + 1) * mono.size / 16).coerceAtMost(mono.size)
            var energy = 0f
            for (j in a until b) energy += mono[j] * mono[j]
            out[32 + i] = sqrt(energy / max(1, b - a))
        }

        for (i in 0 until 8) {
            val a = i * mono.size / 8
            val b = ((i + 1) * mono.size / 8).coerceAtMost(mono.size)
            var crossings = 0
            for (j in (a + 1) until b) {
                if ((mono[j] >= 0f) != (mono[j - 1] >= 0f)) crossings++
            }
            out[48 + i] = crossings.toFloat() / max(1, b - a)
        }

        val minLag = (sample.sampleRate / 320).coerceAtLeast(1)
        val maxLag = (sample.sampleRate / 80)
            .coerceAtMost(mono.size / 3)
            .coerceAtLeast(minLag + 1)
        for (i in 0 until 8) {
            val lag = minLag + (maxLag - minLag) * i / 7
            var num = 0f
            var denA = 0f
            var denB = 0f
            val limit = mono.size - lag
            for (j in 0 until limit step 2) {
                val a = mono[j]
                val b = mono[j + lag]
                num += a * b
                denA += a * a
                denB += b * b
            }
            out[56 + i] = if (denA <= 1e-8f || denB <= 1e-8f) 0f else num / sqrt(denA * denB)
        }

        VectorMath.l2NormalizeInPlace(out)
        return Embedding(descriptor.modelId, descriptor.modelVersion, out)
    }

    private fun normalize(samples: ShortArray): FloatArray {
        val n = minOf(samples.size, 16_000)
        val out = FloatArray(n)
        var mean = 0f
        for (i in 0 until n) {
            val src = i.toLong() * samples.size / n
            val value = samples[src.toInt()].toFloat() / 32768f
            out[i] = value
            mean += value
        }
        mean /= max(1, n)
        var peak = 1e-4f
        for (i in out.indices) {
            out[i] -= mean
            peak = max(peak, abs(out[i]))
        }
        val gain = 1f / peak
        for (i in out.indices) out[i] *= gain
        return out
    }

    private fun goertzelPower(x: FloatArray, sampleRate: Int, hz: Float): Float {
        val omega = (2.0 * PI * hz / sampleRate).toFloat()
        val coeff = 2f * cos(omega)
        var s0: Float
        var s1 = 0f
        var s2 = 0f
        val step = if (x.size > 8_000) 2 else 1
        var i = 0
        while (i < x.size) {
            val window = (0.54 - 0.46 * cos(2.0 * PI * i / max(1, x.size - 1))).toFloat()
            s0 = x[i] * window + coeff * s1 - s2
            s2 = s1
            s1 = s0
            i += step
        }
        return (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0f) / max(1, x.size)
    }
}
