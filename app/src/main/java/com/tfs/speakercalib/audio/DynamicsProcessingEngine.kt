package com.tfs.speakercalib.audio

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import com.tfs.speakercalib.model.LoudnessMakeup
import com.tfs.speakercalib.model.PlaybackTuning
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Session-0 apply path (API 28+). Maps fitted PEQ to DynamicsProcessing PreEQ bands;
 * loudness contour on PostEQ when active.
 */
class DynamicsProcessingEngine(context: Context) : ApplyEngine {
    private val tag = "DynamicsProcessingEngine"
    @Suppress("UNUSED_PARAMETER")
    private val appContext = context.applicationContext

    private var effect: DynamicsProcessing? = null
    private val bandCount = DEFAULT_BAND_COUNT
    private var loudnessExtraGainDb = 0f
    /** Extra dB added to sub-250 Hz PreEQ bands for loudness bass taper (delta from nominal shelf). */
    private var bassShelfDeltaDb: Float? = null
    /** Per-band contour on PostEQ while loudness compensation is active. */
    private var loudnessContourBandDb: FloatArray? = null
    private var lastPreqCutoff: FloatArray? = null
    private var lastPreqGain: FloatArray? = null
    private var lastInputGainDb = 0f
    private var channelTrimLeftDb = 0f
    private var channelTrimRightDb = 0f
    private var limiterCeilingDbfs = PlaybackLimiterConfig.DEFAULT_CEILING_DBFS
    private var makeupMode: LoudnessMakeup = LoudnessMakeup.Protected

    var attached: Boolean = false
        private set

    var mbcEnabled: Boolean = false
        private set

    override fun attach(): Boolean {
        release()
        if (tryAttach(useMbc = true)) {
            return true
        }
        Log.w(tag, "DynamicsProcessing with MBC failed; retrying without MBC")
        return tryAttach(useMbc = false)
    }

    private fun tryAttach(useMbc: Boolean): Boolean {
        return try {
            val limiter = PlaybackLimiterConfig.buildLimiter(limiterCeilingDbfs, makeupMode)
            val mbcBands = if (useMbc) PlaybackLimiterConfig.MBC_BAND_COUNT else 0
            val config = DynamicsProcessing.Config.Builder(
                /* variant= */ 0,
                /* channelCount= */ 2,
                /* preEqInUse= */ true,
                /* preEqBandCount= */ bandCount,
                /* mbcInUse= */ useMbc,
                /* mbcBandCount= */ mbcBands,
                /* postEqInUse= */ true,
                /* postEqBandCount= */ bandCount,
                /* limiterInUse= */ true,
            ).setLimiterAllChannelsTo(limiter).build()
            val fx = DynamicsProcessing(0, SESSION_ID, config).apply {
                enabled = true
            }
            if (useMbc) {
                PlaybackLimiterConfig.applyMbcBands(fx, makeupMode)
            }
            effect = fx
            mbcEnabled = useMbc
            attached = true
            logLimiterState("attach")
            true
        } catch (t: Throwable) {
            Log.e(tag, "DynamicsProcessing attach failed (mbc=$useMbc)", t)
            effect = null
            attached = false
            mbcEnabled = false
            false
        }
    }

    fun setLimiterProfile(ceilingDbfs: Float, makeup: LoudnessMakeup) {
        limiterCeilingDbfs = ceilingDbfs.coerceAtMost(0f)
        makeupMode = makeup
        val fx = effect ?: return
        val limiter = PlaybackLimiterConfig.buildLimiter(limiterCeilingDbfs, makeupMode)
        fx.setLimiterAllChannelsTo(limiter)
        if (mbcEnabled) {
            PlaybackLimiterConfig.applyMbcBands(fx, makeupMode)
        }
        logLimiterState("setLimiterProfile")
    }

    fun setLimiterCeilingDbfs(db: Float) {
        setLimiterProfile(db, makeupMode)
    }

    fun setChannelTrimDb(left: Float, right: Float) {
        channelTrimLeftDb = left
        channelTrimRightDb = right
        effect?.let { pushCachedEqAndGain(it) }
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
        makeupMode = tuning.loudnessMakeup
        setLimiterProfile(limiterCeilingDbfs, makeupMode)
        lastPreqCutoff = preqCutoffHz
        lastPreqGain = preqGainDb
        lastInputGainDb = inputGainDb
        if (!tuning.calibrationEnabled) {
            setFlatPreEq(fx)
            setFlatPostEq(fx)
            applyInputGains(fx, bypassLevelMatchDb + loudnessExtraGainDb)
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
                val band = DynamicsProcessing.EqBand(true, preqCutoffHz[index], gain)
                fx.setPreEqBandAllChannelsTo(index, band)
            }
        } else {
            setFlatPreEq(fx)
        }
        if (contour != null) {
            val edges = logBandEdges(bandCount)
            for (index in 0 until bandCount) {
                val band = DynamicsProcessing.EqBand(true, edges[index + 1], contour[index])
                fx.setPostEqBandAllChannelsTo(index, band)
            }
        } else {
            setFlatPostEq(fx)
        }
        applyInputGains(fx, lastInputGainDb + loudnessExtraGainDb)
    }

    private fun applyInputGains(fx: DynamicsProcessing, baseDb: Float) {
        fx.setInputGainbyChannel(0, baseDb + channelTrimLeftDb)
        fx.setInputGainbyChannel(1, baseDb + channelTrimRightDb)
    }

    override fun release() {
        effect?.release()
        effect = null
        attached = false
        mbcEnabled = false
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

    private fun setFlatPostEq(fx: DynamicsProcessing) {
        val edges = logBandEdges(bandCount)
        for (index in 0 until bandCount) {
            val band = DynamicsProcessing.EqBand(true, edges[index + 1], 0f)
            fx.setPostEqBandAllChannelsTo(index, band)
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

        /** Band center frequencies matching Python `dp_band_centers`. */
        fun dpBandCenterHz(bandCount: Int): FloatArray {
            val edges = FloatArray(bandCount + 1)
            val ratio = 1000f / 20f
            for (i in 0..bandCount) {
                edges[i] = (20f * ratio.pow(i.toFloat() / bandCount)).coerceIn(20f, 20_000f)
            }
            edges[bandCount] = 20_000f
            return FloatArray(bandCount) { index ->
                sqrt(edges[index] * edges[index + 1])
            }
        }

        fun geometricBandEdges(bandCount: Int): FloatArray = dpBandCenterHz(bandCount)
    }
}