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
    private var loudnessExtraGainDb = 0f
    /** Extra dB added to sub-250 Hz PreEQ bands for loudness bass taper (delta from nominal shelf). */
    private var bassShelfDeltaDb: Float? = null
    /** Per-band ISO-style contour offsets while loudness compensation is active. */
    private var loudnessContourBandDb: FloatArray? = null
    private var lastPreqCutoff: FloatArray? = null
    private var lastPreqGain: FloatArray? = null
    private var lastInputGainDb = 0f
    private var limiterCeilingDbfs = PlaybackLimiterConfig.DEFAULT_CEILING_DBFS

    override fun attach(): Boolean {
        release()
        return try {
            val limiter = PlaybackLimiterConfig.buildLimiter(limiterCeilingDbfs)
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
            ).setLimiterAllChannelsTo(limiter).build()
            effect = DynamicsProcessing(0, SESSION_ID, config).apply {
                enabled = true
            }
            logLimiterState("attach")
            true
        } catch (t: Throwable) {
            Log.e(tag, "DynamicsProcessing unavailable on this device", t)
            false
        }
    }

    fun setLimiterCeilingDbfs(db: Float) {
        limiterCeilingDbfs = db.coerceAtMost(0f)
        val fx = effect ?: return
        val limiter = PlaybackLimiterConfig.buildLimiter(limiterCeilingDbfs)
        fx.setLimiterAllChannelsTo(limiter)
        logLimiterState("setLimiterCeilingDbfs")
    }

    fun setLoudnessExtras(
        extraInputGainDb: Float,
        bassShelfDeltaDb: Float?,
        contourBandDb: FloatArray? = null,
    ) {
        loudnessExtraGainDb = extraInputGainDb
        this.bassShelfDeltaDb = bassShelfDeltaDb
        loudnessContourBandDb = contourBandDb?.takeIf { it.size == bandCount }
        val fx = effect ?: return
        pushCachedEqAndGain(fx)
    }

    override fun apply(
        tuning: PlaybackTuning,
        bypassLevelMatchDb: Float,
        preqCutoffHz: FloatArray?,
        preqGainDb: FloatArray?,
        inputGainDb: Float,
    ) {
        val fx = effect ?: return
        lastPreqCutoff = preqCutoffHz
        lastPreqGain = preqGainDb
        lastInputGainDb = inputGainDb
        if (!tuning.calibrationEnabled) {
            setFlatPreEq(fx)
            fx.setInputGainAllChannelsTo(bypassLevelMatchDb + loudnessExtraGainDb)
            return
        }
        pushCachedEqAndGain(fx)
    }

    private fun pushCachedEqAndGain(fx: DynamicsProcessing) {
        val preqCutoffHz = lastPreqCutoff
        val preqGainDb = lastPreqGain
        val contour = loudnessContourBandDb
        if (preqCutoffHz != null && preqGainDb != null &&
            preqCutoffHz.size == bandCount && preqGainDb.size == bandCount
        ) {
            val bassDelta = bassShelfDeltaDb
            for (index in 0 until bandCount) {
                var gain = preqGainDb[index]
                if (bassDelta != null && bassDelta != 0f && preqCutoffHz[index] < 250f) {
                    gain += bassDelta
                }
                if (contour != null) {
                    gain += contour[index]
                }
                val band = DynamicsProcessing.EqBand(
                    true,
                    preqCutoffHz[index],
                    gain,
                )
                fx.setPreEqBandAllChannelsTo(index, band)
            }
        } else {
            setFlatPreEq(fx)
        }
        fx.setInputGainAllChannelsTo(lastInputGainDb + loudnessExtraGainDb)
    }

    override fun release() {
        effect?.release()
        effect = null
    }

    private fun logLimiterState(reason: String) {
        val fx = effect ?: return
        runCatching {
            val lim = fx.getLimiterByChannelIndex(0)
            Log.d(
                tag,
                "limiter ($reason): th=${lim.threshold} dBFS atk=${lim.attackTime} ms " +
                    "rel=${lim.releaseTime} ms ratio=${lim.ratio} post=${lim.postGain} dB",
            )
        }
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