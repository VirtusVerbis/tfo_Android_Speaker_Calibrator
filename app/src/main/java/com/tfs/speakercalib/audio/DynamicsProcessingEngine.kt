package com.tfs.speakercalib.audio

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import com.tfs.speakercalib.model.PlaybackTuning
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Session-0 apply path (API 28+). Maps fitted PEQ to DynamicsProcessing PreEQ bands.
 */
class DynamicsProcessingEngine(context: Context) : ApplyEngine {
    private val tag = "DynamicsProcessingEngine"
    @Suppress("UNUSED_PARAMETER")
    private val appContext = context.applicationContext

    private var effect: DynamicsProcessing? = null
    private val bandCount = 32

    override fun attach(): Boolean {
        release()
        return try {
            val config = DynamicsProcessing.Config.Builder(
                /* variant= */ 0,
                /* channelCount= */ 2,
                /* preEqInUse= */ true,
                /* preEqBandCount= */ bandCount,
                /* mbcInUse= */ false,
                /* mbcBandCount= */ 0,
                /* postEqInUse= */ false,
                /* postEqBandCount= */ 0,
                /* limiterInUse= */ true,
            ).build()
            effect = DynamicsProcessing(0, SESSION_ID, config).apply {
                enabled = true
            }
            true
        } catch (t: Throwable) {
            Log.e(tag, "DynamicsProcessing unavailable on this device", t)
            false
        }
    }

    override fun apply(
        tuning: PlaybackTuning,
        bypassLevelMatchDb: Float,
        preqCutoffHz: FloatArray?,
        preqGainDb: FloatArray?,
        inputGainDb: Float,
    ) {
        val fx = effect ?: return
        if (!tuning.calibrationEnabled) {
            setFlatPreEq(fx)
            fx.setInputGainAllChannelsTo(bypassLevelMatchDb)
            return
        }
        if (preqCutoffHz != null && preqGainDb != null &&
            preqCutoffHz.size == bandCount && preqGainDb.size == bandCount
        ) {
            for (index in 0 until bandCount) {
                val band = DynamicsProcessing.EqBand(
                    true,
                    preqCutoffHz[index],
                    preqGainDb[index],
                )
                fx.setPreEqBandAllChannelsTo(index, band)
            }
        } else {
            setFlatPreEq(fx)
        }
        fx.setInputGainAllChannelsTo(inputGainDb)
    }

    override fun release() {
        effect?.release()
        effect = null
    }

    private fun setFlatPreEq(fx: DynamicsProcessing) {
        val edges = logBandEdges(bandCount)
        for (index in 0 until bandCount) {
            val band = DynamicsProcessing.EqBand(true, edges[index + 1], 0f)
            fx.setPreEqBandAllChannelsTo(index, band)
        }
    }

    private fun logBandEdges(count: Int): FloatArray {
        val edges = FloatArray(count + 1)
        val ratio = 1000f / 20f
        for (i in 0..count) {
            edges[i] = (20f * ratio.pow(i.toFloat() / count)).coerceIn(20f, 20_000f)
        }
        edges[count] = 20_000f
        return edges
    }

    companion object {
        const val SESSION_ID = 0
        const val DEFAULT_BAND_COUNT = 32

        fun geometricBandEdges(bandCount: Int): FloatArray {
            val edges = FloatArray(bandCount)
            var previous = 20f
            val ratio = (1000f / 20f).pow(1f / bandCount)
            for (i in 0 until bandCount) {
                previous *= ratio
                edges[i] = sqrt(previous * (previous * ratio)).coerceIn(30f, 20_000f)
            }
            return edges
        }
    }
}