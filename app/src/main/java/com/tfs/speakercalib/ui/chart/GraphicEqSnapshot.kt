package com.tfs.speakercalib.ui.chart

import com.tfs.speakercalib.audio.DynamicsProcessingEngine
import com.tfs.speakercalib.audio.PlaybackLimiterConfig
import com.tfs.speakercalib.model.LoudnessMakeup
import kotlin.math.max

data class GraphicEqSnapshot(
    val hasProfile: Boolean,
    val calibrationEnabled: Boolean,
    val centersHz: FloatArray,
    val cutoffsHz: FloatArray,
    val preEqDb: FloatArray,
    val postEqDb: FloatArray,
    val deepBassDb: FloatArray,
    val inputGainDb: Float,
    val mbcActive: Boolean,
    val mbcBandIndex: IntArray,
    val limiterCeilingDbfs: Float,
) {
    val bandCount: Int get() = centersHz.size

    companion object {
        fun idle(
            calibrationEnabled: Boolean = true,
            limiterCeilingDbfs: Float = PlaybackLimiterConfig.DEFAULT_CEILING_DBFS,
        ): GraphicEqSnapshot {
            val bandCount = DynamicsProcessingEngine.DEFAULT_BAND_COUNT
            val centers = DynamicsProcessingEngine.dpBandCenterHz(bandCount)
            val cutoffs = FloatArray(bandCount) { index ->
                val edges = bandEdges(bandCount)
                edges[index + 1]
            }
            return GraphicEqSnapshot(
                hasProfile = false,
                calibrationEnabled = calibrationEnabled,
                centersHz = centers,
                cutoffsHz = cutoffs,
                preEqDb = FloatArray(bandCount),
                postEqDb = FloatArray(bandCount),
                deepBassDb = FloatArray(bandCount),
                inputGainDb = 0f,
                mbcActive = false,
                mbcBandIndex = IntArray(bandCount) { -1 },
                limiterCeilingDbfs = limiterCeilingDbfs,
            )
        }

        fun bandEdges(bandCount: Int = DynamicsProcessingEngine.DEFAULT_BAND_COUNT): FloatArray {
            val edges = FloatArray(bandCount + 1)
            val ratio = 1000.0 / 20.0
            for (i in 0..bandCount) {
                edges[i] = (20.0 * Math.pow(ratio, i.toDouble() / bandCount)).toFloat()
                    .coerceIn(20f, 20_000f)
            }
            edges[bandCount] = 20_000f
            return edges
        }
    }
}

object GraphicEqSnapshotBuilder {
    private const val BASS_SHELF_CUTOFF_HZ = 250f
    private const val DEEP_BASS_MAX_LIFT_DB = 6f

    fun build(
        centersHz: FloatArray,
        cutoffsHz: FloatArray,
        preEqDb: FloatArray,
        bassShelfDeltaDb: Float?,
        postEqDb: FloatArray?,
        loudnessEnabled: Boolean,
        inputGainDb: Float,
        deepBassEnabled: Boolean,
        deepBassCornerHz: Float,
        deepBassCeilHz: Float,
        deepBassStrength: Float,
        makeup: LoudnessMakeup,
        mbcAttached: Boolean,
        limiterCeilingDbfs: Float,
        calibrationEnabled: Boolean,
        hasProfile: Boolean,
    ): GraphicEqSnapshot {
        val bandCount = DynamicsProcessingEngine.DEFAULT_BAND_COUNT
        require(centersHz.size == bandCount)
        require(cutoffsHz.size == bandCount)
        val pre = FloatArray(bandCount)
        val post = FloatArray(bandCount)
        val deep = FloatArray(bandCount)
        val mbcIndex = IntArray(bandCount) { -1 }
        val applyEq = hasProfile && calibrationEnabled
        val mbcActive = applyEq && mbcAttached && PlaybackLimiterConfig.useMbc(makeup)
        for (i in 0 until bandCount) {
            if (applyEq) {
                var gain = preEqDb.getOrElse(i) { 0f }
                if (bassShelfDeltaDb != null && bassShelfDeltaDb != 0f &&
                    cutoffsHz[i] < BASS_SHELF_CUTOFF_HZ
                ) {
                    gain += bassShelfDeltaDb
                }
                pre[i] = gain
                post[i] = if (loudnessEnabled) postEqDb?.getOrElse(i) { 0f } ?: 0f else 0f
            }
            deep[i] = deepBassLiftDb(
                centerHz = centersHz[i],
                cornerHz = deepBassCornerHz,
                ceilHz = deepBassCeilHz,
                strength = deepBassStrength,
                enabled = hasProfile && deepBassEnabled,
            )
            if (mbcActive) {
                mbcIndex[i] = mbcBandIndex(centersHz[i])
            }
        }
        return GraphicEqSnapshot(
            hasProfile = hasProfile,
            calibrationEnabled = calibrationEnabled,
            centersHz = centersHz,
            cutoffsHz = cutoffsHz,
            preEqDb = pre,
            postEqDb = post,
            deepBassDb = deep,
            inputGainDb = if (hasProfile) inputGainDb else 0f,
            mbcActive = mbcActive,
            mbcBandIndex = mbcIndex,
            limiterCeilingDbfs = limiterCeilingDbfs,
        )
    }

    fun deepBassLiftDb(
        centerHz: Float,
        cornerHz: Float,
        ceilHz: Float,
        strength: Float,
        enabled: Boolean,
    ): Float {
        if (!enabled) return 0f
        val topHz = max(cornerHz, ceilHz).coerceAtLeast(40f)
        if (centerHz >= topHz) return 0f
        val taper = (1f - (centerHz / topHz)).coerceIn(0f, 1f)
        return DEEP_BASS_MAX_LIFT_DB * strength.coerceIn(0.2f, 1f) * taper
    }

    fun mbcBandIndex(centerHz: Float): Int =
        if (centerHz < PlaybackLimiterConfig.MBC_CROSSOVER_LOW_HZ) 0 else 1
}
