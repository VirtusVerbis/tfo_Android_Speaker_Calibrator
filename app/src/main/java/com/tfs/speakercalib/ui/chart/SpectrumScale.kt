package com.tfs.speakercalib.ui.chart

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow

enum class SpectrumScale {
    Log,
    Mel,
    ;

    fun toStorageKey(): String = when (this) {
        Log -> "log"
        Mel -> "mel"
    }

    companion object {
        fun fromStorageKey(key: String?): SpectrumScale =
            if (key == "mel") Mel else Log
    }
}

object SpectrumBands {
    const val BAND_COUNT = 64
    const val MIN_HZ = 20f
    const val MAX_HZ = 20_000f

    fun edges(
        scale: SpectrumScale,
        bandCount: Int = BAND_COUNT,
    ): FloatArray {
        val edges = FloatArray(bandCount + 1)
        for (i in 0..bandCount) {
            val t = i.toFloat() / bandCount
            edges[i] = hzAtFraction(t, scale)
        }
        edges[0] = MIN_HZ
        edges[bandCount] = MAX_HZ
        return edges
    }

    fun fractionForHz(hz: Float, scale: SpectrumScale): Float {
        val clamped = hz.coerceIn(MIN_HZ, MAX_HZ)
        return when (scale) {
            SpectrumScale.Log -> {
                (ln(clamped / MIN_HZ) / ln(MAX_HZ / MIN_HZ)).coerceIn(0f, 1f)
            }
            SpectrumScale.Mel -> {
                val minMel = hzToMel(MIN_HZ)
                val maxMel = hzToMel(MAX_HZ)
                ((hzToMel(clamped) - minMel) / (maxMel - minMel)).coerceIn(0f, 1f)
            }
        }
    }

    private fun hzAtFraction(t: Float, scale: SpectrumScale): Float {
        val clamped = t.coerceIn(0f, 1f)
        return when (scale) {
            SpectrumScale.Log -> MIN_HZ * (MAX_HZ / MIN_HZ).pow(clamped)
            SpectrumScale.Mel -> {
                val minMel = hzToMel(MIN_HZ)
                val maxMel = hzToMel(MAX_HZ)
                melToHz(minMel + (maxMel - minMel) * clamped)
            }
        }
    }

    private fun hzToMel(hz: Float): Float =
        (2595.0 * log10(1.0 + hz / 700.0)).toFloat()

    private fun melToHz(mel: Float): Float =
        (700.0 * (10.0.pow(mel / 2595.0) - 1.0)).toFloat()
}
