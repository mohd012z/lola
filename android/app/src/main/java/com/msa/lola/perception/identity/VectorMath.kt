package com.msa.lola.perception.identity

import kotlin.math.sqrt

object VectorMath {
    fun l2NormalizeInPlace(values: FloatArray) {
        var sum = 0.0
        for (v in values) sum += v.toDouble() * v
        val norm = sqrt(sum).toFloat()
        if (norm <= 1e-12f) return
        for (i in values.indices) values[i] /= norm
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "embedding dimensions differ" }
        var dot = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i]
            aa += a[i].toDouble() * a[i]
            bb += b[i].toDouble() * b[i]
        }
        if (aa <= 1e-20 || bb <= 1e-20) return 0f
        return (dot / sqrt(aa * bb)).toFloat().coerceIn(-1f, 1f)
    }

    fun compatible(a: Embedding, b: Embedding): Boolean =
        a.modelId == b.modelId &&
            a.modelVersion == b.modelVersion &&
            a.values.size == b.values.size
}
